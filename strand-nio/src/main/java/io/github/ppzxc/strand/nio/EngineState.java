package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Connection fields and the owner-thread queue shared by the engine split. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason =
                "Connection state bundles NIO passage, progress, and budget types from the internal transport package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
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
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, OutgoingEntry> pending = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<Long, IncomingRequest> incoming = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, HeldBytes> heldBytes = new HashMap<>();

    EngineState(final NioStrandConnection facade, final ConnectionParams params) {
        this.facade = facade;
        this.params = params;
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        this.collectionSpace = CollectionSpace.of(
                ProgressSpace.eventSlots(
                        params.budgets().usage(Resource.RESULT_EVENT_BYTES).limit(), params.maxFrameSize()),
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

    /** Owner-thread read, write, and clock state. */
    class LoopIo {
        final Endpoint coreEndpoint;
        final Passage passage;
        final long origin;
        long lastElapsed;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean finished;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean abandoned;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean closedSeen;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "EngineLoop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean transportGone;

        boolean outputShutdown;

        @SuppressFBWarnings(
                value = "AT_NONATOMIC_64BIT_PRIMITIVE",
                justification = "The connection-owner thread alone writes and reads finishDeadline.")
        @PolicyException(
                rule = "AT_NONATOMIC_64BIT_PRIMITIVE",
                reason = "The connection-owner thread alone writes and reads finishDeadline.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        long finishDeadline;

        @Nullable
        IOException ioFailure;

        @Nullable
        Throwable endCause;

        byte[] input = EMPTY;

        @SuppressFBWarnings(
                value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                justification = "The connection-owner thread alone receives input and updates its position.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason = "The connection-owner thread alone receives input and updates its position.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                reason = "The connection-owner thread alone receives input and updates its position.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        int inputPos;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification = "The connection-owner thread alone receives input and updates its position.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "processInput alone updates inputStalled while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean inputStalled;

        @Nullable
        EndpointOutput writing;

        byte[] writingBytes = EMPTY;

        @SuppressFBWarnings(
                value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                justification =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                reason =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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

        final void advanceClock() {
            final long elapsed = Math.max(lastElapsed, params.nanoTime() - origin);
            lastElapsed = elapsed;
            coreEndpoint.advanceTo(elapsed);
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
            return coreEndpoint.pendingOutputBytes()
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
            if (closedSeen) {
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
        @PolicyException(
                rule = "PMD.NullAssignment",
                reason = "Clearing completed output releases its payload buffer from this loop.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        final boolean writeOutputs() throws IOException {
            boolean progressed = false;
            boolean result = false;
            for (; ; ) {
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
