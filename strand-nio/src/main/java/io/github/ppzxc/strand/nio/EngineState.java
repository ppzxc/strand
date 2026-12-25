package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EngineState {
    static final int MAX_STEP_UNITS = 64;
    static final byte[] EMPTY = new byte[0];
    static final long NANOS_PER_MILLI = 1_000_000L;
    static final long NO_DEADLINE = Long.MIN_VALUE;
    static final long EARLY_OVERHEAD = 64;
    private static final long CLOSE_SLOTS = 1;

    final NioStrandConnection facade;
    final ConnectionParams params;
    final CollectionSpace collectionSpace;
    final CollectionSpace drainSpace;
    final Queue<EngineCommand> commands = new ConcurrentLinkedQueue<>();
    final ResultCompletion<CloseNotice> closedResult;
    final AtomicBoolean closeSubmitted = new AtomicBoolean();
    final AtomicBoolean abortRequested = new AtomicBoolean();
    final AtomicBoolean stopped = new AtomicBoolean();
    final AtomicReference<Passage> openedPassage = new AtomicReference<>(NotOpenedPassage.INSTANCE);
    final AtomicReference<@Nullable RequestHandler> activeHandler = new AtomicReference<>();
    final AtomicBoolean handlerPrepared = new AtomicBoolean();
    PreparationStage stage;
    final PreparationState preparation = new PreparationState();
    final Deque<Event> earlyRequests = new ArrayDeque<>();

    @Nullable
    Endpoint loopEndpoint;

    boolean releasedNotified;
    CloseNotice finalNotice = CloseNotice.disconnected(null);

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    final Map<Long, OutgoingEntry> pending = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    final Map<Long, IncomingRequest> incoming = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    private final Map<Long, HeldBytes> heldBytes = new HashMap<>();

    EngineState(final NioStrandConnection facade, final ConnectionParams params) {
        this.facade = facade;
        this.params = params;
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        final int eventSlots = ProgressSpace.eventSlots(
                params.budgets().usage(Resource.RESULT_EVENT_BYTES).limit(), params.maxFrameSize());
        this.drainSpace = CollectionSpace.of(eventSlots, Integer.MAX_VALUE);
        this.collectionSpace = CollectionSpace.of(
                eventSlots,
                ProgressSpace.outputSlots(
                        params.budgets().usage(Resource.CONTROL_OUTPUT_BYTES).limit()));
        this.closedResult = new ResultCompletion<>(
                params.executor(),
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget(),
                new ObservationBudget(CLOSE_SLOTS));
    }

    final void submit(final EngineCommand command) {
        commands.add(command);
        wake();
        if (stopped.get()) {
            abandonRemaining();
        }
    }

    final void wake() {
        Objects.requireNonNull(openedPassage.get()).wakeup();
    }

    final void abandonRemaining() {
        EngineCommand command = commands.poll();
        while (command != null) {
            command.abandon();
            command = commands.poll();
        }
    }

    final void holdBytes(final long streamId, final Resource resource, final long amount) {
        if (amount > 0) {
            heldBytes.put(streamId, new HeldBytes(resource, amount));
        }
    }

    final void returnHeldBytes(final long streamId) {
        final HeldBytes held = heldBytes.remove(streamId);
        if (held != null) {
            params.budgets().release(held.resource, held.amount);
        }
    }

    final void returnAllHeldBytes() {
        for (final HeldBytes held : heldBytes.values()) {
            params.budgets().release(held.resource, held.amount);
        }
        heldBytes.clear();
    }

    final void releaseSlots() {
        dropEarlyRequests(false);
        returnAllHeldBytes();
        params.releasePreparationBytes();
        ConnectionAdmission.releaseReservedProgress(params.budgets(), params.space());
        params.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        preparation.releaseSlot(() -> params.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
    }

    final void dropEarlyRequests(final boolean refuse) {
        final Endpoint endpoint = loopEndpoint;
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            if (refuse && endpoint != null) {
                endpoint.refuseRequest(early.streamId());
            }
            params.budgets()
                    .release(
                            Resource.PREPARATION_BYTES,
                            (long) early.body().length + early.extensions().length + EARLY_OVERHEAD);
        }
    }

    final void releaseOutgoing(final long bytes) {
        params.budgets().release(Resource.OUTGOING_BYTES, bytes);
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    final void releaseOutgoingRequest() {
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    class LoopIo {
        final Endpoint coreEndpoint;
        final Passage passage;
        final long origin;
        long lastElapsed;

        boolean finished;

        boolean abandoned;

        boolean closedSeen;

        boolean transportGone;

        boolean outputEnded;

        long finishDeadline;

        @Nullable
        Throwable ioFailure;

        @Nullable
        Throwable endCause;

        byte[] input = EMPTY;

        int inputPos;

        boolean inputStalled;

        @Nullable
        EndpointOutput writing;

        byte[] writingBytes = EMPTY;

        int writingOffset;

        LoopIo(final Passage passage) {
            this.passage = passage;
            this.origin = params.nanoTime();
            this.coreEndpoint = params.role() == ConnectionParams.Role.CLIENT
                    ? Endpoint.client(params.config)
                    : Endpoint.server(params.config);
            loopEndpoint = this.coreEndpoint;
        }

        final Endpoint endpoint() {
            return coreEndpoint;
        }

        final void observeTime() {
            coreEndpoint.observeTime(elapsedNanos());
        }

        final void advanceClock() {
            coreEndpoint.advanceTo(elapsedNanos());
        }

        private long elapsedNanos() {
            lastElapsed = Math.max(lastElapsed, params.nanoTime() - origin);
            return lastElapsed;
        }

        final void abandon() {
            abandoned = true;
            coreEndpoint.disconnect();
            finished = true;
        }

        final void transportFailed(final IOException cause) {
            transportGone = true;
            if (closedSeen) {
                finished = true;
                return;
            }
            if (ioFailure == null) {
                ioFailure = cause;
            }
            coreEndpoint.disconnect();
        }

        final boolean backlogged() {
            return !outputEnded
                    && coreEndpoint.pendingOutputBytes()
                            > WriteQueueLimit.of(
                                    coreEndpoint.peerMaxFrameSize(),
                                    coreEndpoint.peerMaxConcurrentStreams(),
                                    coreEndpoint.ownMaxConcurrentStreams(),
                                    params.writeQueueBytes());
        }

        final long waitLimitMs() {
            long limitNanos = Long.MAX_VALUE;
            final OptionalLong next = coreEndpoint.nextDeadlineNanos();
            if (next.isPresent()) {
                limitNanos = next.getAsLong() - (params.nanoTime() - origin);
            }
            if (preparation.isPreparing()) {
                limitNanos = Math.min(limitNanos, params.prepDeadlineAt() - params.nanoTime());
            }
            if (closedSeen || outputEnded) {
                limitNanos = Math.min(limitNanos, finishDeadline - params.nanoTime());
            }
            final long limitMs;
            if (limitNanos == Long.MAX_VALUE) {
                limitMs = -1;
            } else {
                limitMs = limitNanos <= 0 ? 0 : Math.min(limitNanos / NANOS_PER_MILLI + 1, Integer.MAX_VALUE);
            }
            return limitMs;
        }

        @SuppressWarnings("PMD.NullAssignment")
        final boolean writeOutputs() throws IOException {
            boolean progressed = false;
            boolean result = false;
            while (!outputEnded) {
                final EndpointOutput output = coreEndpoint.nextOutput();
                if (output == null) {
                    writing = null;
                    returnAllHeldBytes();
                    result = true;
                    break;
                }
                if (writing == null || writing.id() != output.id()) {
                    writing = output;
                    writingBytes = output.readOnlyBytes();
                    writingOffset = 0;
                }
                final int remaining = writingBytes.length - writingOffset;
                final int count = passage.writeBytes(writingBytes, writingOffset, remaining);
                if (count > 0) {
                    coreEndpoint.outputProgress(output.id(), count);
                    writingOffset += count;
                    progressed = true;
                    if (writingOffset == writingBytes.length) {
                        returnHeldBytes(output.applicationStreamId());
                        writing = null;
                    }
                }
                if (count < remaining) {
                    result = progressed;
                    break;
                }
            }
            return result;
        }
    }

    private static final class HeldBytes {
        final Resource resource;
        final long amount;

        HeldBytes(final Resource resource, final long amount) {
            this.resource = resource;
            this.amount = amount;
        }
    }
}
