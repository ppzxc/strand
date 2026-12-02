package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.ArrayList;
import java.util.Objects;
import java.util.logging.Level;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EngineRequest extends EnginePart3 {
    EngineRequest(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void submit(final Command command) {
        commands.add(command);
        wake();
        if (stopped.get()) {
            abandonRemaining();
        }
    }

    void abandonRemaining() {
        Command command = commands.poll();
        while (command != null) {
            command.abandon();
            command = commands.poll();
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A rejected wake must drop queued commands instead of leaving them stranded off the event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void wake() {
        if (!wakeQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            loop.execute(() -> {
                wakeQueued.set(false);
                final ConnectionEngine.EngineLoop current = active;
                if (current != null) {
                    current.drive();
                }
            });
        } catch (RuntimeException e) {
            wakeQueued.set(false);
            abandonRemaining();
        }
    }

    void abort() {
        abortRequested.set(true);
        wake();
    }

    void releaseSlots() {
        dropEarlyRequests(false);
        returnAllHeldBytes();
        connectionParams.releaseAllPreparationBytes();
        releaseProgress(connectionParams.budgets(), connectionParams.space, progressKinds().length);
        connectionParams.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        releasePreparingSlot();
    }

    @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "Failure diagnostics must not throw a second exception while the request handler failure is being contained.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Logging a handler failure must swallow every logging failure so the original request failure stays contained.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        if (ConnectionEngine.LOGGER.isLoggable(Level.WARNING)) {
            try {
                ConnectionEngine.LOGGER.log(
                        Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitizedFailure(failure));
            } catch (RuntimeException ignored) {
            }
        }
    }

    void failLeftovers() {
        pending.values().forEach(entry -> entry.finish(Status.UNAVAILABLE, Certainty.UNKNOWN, ConnectionEngine.EMPTY));
        pending.clear();
        new ArrayList<>(incoming.values())
                .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
    }

    void onRequestReset(final Event event) {
        if (earlyRequests.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            }
            return same;
        })) {
            return;
        }
        final IncomingRequest request = incoming.get(event.streamId());
        if (request != null) {
            finishIncoming(
                    request.state(), RequestEnd.peerReset(event.resetErrorCode().getAsLong()));
        }
    }

    void shutdownAbort() {
        connectionParams.cancelAttempt();
        abort();
    }

    interface Command {
        void execute(ConnectionEngine.EngineLoop loop);

        void abandon();
    }

    final class OutgoingEntry {
        static final long NO_TICKET = -1L;
        static final long NO_STREAM = 0L;

        final ResultCompletion<RequestResult> result;
        final int type;

        byte[] extensions;

        byte[] payload;

        final long bytes;
        final long deadlineAtNanos;
        long ticket = NO_TICKET;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean reserved;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "request() supplies a fresh wire encoding and defensive payload copy to this private entry.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        OutgoingEntry(
                final ResultCompletion<RequestResult> result,
                final int type,
                final byte[] extensions,
                final byte[] payload,
                final long bytes,
                final long deadlineAtNanos) {
            this.result = result;
            this.type = type;
            this.extensions = extensions;
            this.payload = payload;
            this.bytes = bytes;
            this.deadlineAtNanos = deadlineAtNanos;
        }

        boolean isDone() {
            return result.isDone();
        }

        void finish(final int status, final Certainty certainty, final byte[] body) {
            finish(status, certainty, body, NO_STREAM);
        }

        void finish(final int status, final Certainty certainty, final byte[] body, final long heldStreamId) {
            releaseBody();
            if (heldStreamId != NO_STREAM && reserved) {
                reserved = false;
                connectionParams.budgets().release(Resource.OUTGOING_REQUESTS, 1);
                holdBytes(heldStreamId, Resource.OUTGOING_BYTES, bytes);
            } else {
                returnReservation();
            }
            result.complete(new RequestResult(status, certainty, body));
        }

        void finishLocally(final int status, final @Nullable Certainty certainty, final @Nullable Resource exhausted) {
            releaseBody();
            returnReservation();
            result.complete(
                    exhausted != null
                            ? RequestResult.resourceExhausted(exhausted)
                            : new RequestResult(status, Objects.requireNonNull(certainty), ConnectionEngine.EMPTY));
        }

        void releaseBody() {
            extensions = ConnectionEngine.EMPTY;
            payload = ConnectionEngine.EMPTY;
        }

        void returnReservation() {
            if (reserved) {
                reserved = false;
                releaseOutgoing(bytes);
            }
        }
    }
}
