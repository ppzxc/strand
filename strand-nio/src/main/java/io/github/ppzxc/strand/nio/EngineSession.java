package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Application-facing request, response, and close entry points. */
@NullMarked
class EngineSession extends EngineIngress {
    EngineSession(final NioStrandConnection facade, final ConnectionParams params) {
        super(facade, params);
    }

    final ResourceUsage usage(final Resource resource) {
        return params.budgets().usage(resource);
    }

    final Result<CloseNotice> closed() {
        return closedResult;
    }

    final void requireServer(final String operation) {
        if (params.role() != ConnectionParams.Role.SERVER) {
            throw new IllegalStateException(operation + "은 서버 연결에서만 부를 수 있다");
        }
    }

    final void abort() {
        abortRequested.set(true);
        wake();
    }

    final void cancelAttempt() {
        submit(new CancelAttemptCommand());
    }

    final RequestHandle request(final Request request, final RequestOptions options) {
        final byte[] extensions = request.extensions().toWire();
        final long bytes = (long) request.payloadLength() + extensions.length;
        final long deadlineAt;
        if (options.deadline().isPresent()) {
            final Duration duration = options.deadline().get();
            long nanos;
            try {
                nanos = duration.toNanos();
            } catch (ArithmeticException e) {
                nanos = Long.MAX_VALUE;
            }
            deadlineAt = Saturating.add(params.nanoTime(), nanos);
        } else {
            deadlineAt = NO_DEADLINE;
        }
        final ResultCompletion<RequestResult> result = new ResultCompletion<>(
                params.executor(),
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final OutgoingEntry entry;
        if (stopped.get()) {
            entry = new OutgoingEntry(this, result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        } else {
            final Resource exhausted = reserveOutgoing(bytes);
            if (exhausted != null) {
                entry = new OutgoingEntry(this, result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
                entry.finishLocally(0, null, exhausted);
            } else {
                entry = new OutgoingEntry(
                        this, result, request.type(), extensions, request.payload(), bytes, deadlineAt);
                entry.reserved = true;
                submit(new RequestCommand(entry));
            }
        }
        return new Handle(entry);
    }

    private @Nullable Resource reserveOutgoing(final long bytes) {
        if (!params.budgets().tryReserve(Resource.OUTGOING_REQUESTS, 1)) {
            return Resource.OUTGOING_REQUESTS;
        }
        return reserveOutgoingBytes(bytes);
    }

    private @Nullable Resource reserveOutgoingBytes(final long bytes) {
        if (params.budgets().tryReserve(Resource.OUTGOING_BYTES, bytes)) {
            return null;
        }
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
        return Resource.OUTGOING_BYTES;
    }

    final Result<ResponseAcceptance> respond(final IncomingRequest request, final int status, final byte[] body) {
        final IncomingState state = request.state();
        final ResultCompletion<ResponseAcceptance> result = new ResultCompletion<>(
                params.executor(),
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final ResponseAcceptance ended = state.endedAcceptance();
        if (ended == null) {
            queueResponse(state, status, body, result);
        } else {
            result.complete(ended);
        }
        return result;
    }

    private void queueResponse(
            final IncomingState state,
            final int status,
            final byte[] body,
            final ResultCompletion<ResponseAcceptance> result) {
        if (state.tryStartResponding()) {
            if (params.budgets().tryReserve(Resource.RESPONSE_BYTES, body.length)) {
                submit(new RespondCommand(state, status, body.clone(), result));
            } else {
                state.stopResponding();
                final ResponseAcceptance nowEnded = state.endedAcceptance();
                result.complete(
                        nowEnded != null ? nowEnded : ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            }
        } else {
            result.complete(ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
        }
    }

    private final class Handle implements RequestHandle {
        private final OutgoingEntry entry;
        private final AtomicBoolean cancelSubmitted = new AtomicBoolean();

        Handle(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public Result<RequestResult> result() {
            return entry.result;
        }

        @Override
        public void cancel() {
            if (!entry.isDone() && cancelSubmitted.compareAndSet(false, true)) {
                submit(new CancelCommand(entry));
            }
        }
    }

    private final class RequestCommand implements EngineCommand {
        private final OutgoingEntry entry;

        RequestCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final LoopEvents loop) {
            loop.advanceClock();
            long remainingMs = 0;
            boolean open = true;
            if (entry.deadlineAtNanos != NO_DEADLINE) {
                final long remaining = entry.deadlineAtNanos - params.nanoTime();
                if (remaining <= 0) {
                    entry.finish(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, EMPTY);
                    open = false;
                } else {
                    remainingMs = remaining / NANOS_PER_MILLI + 1;
                }
            }
            if (open) {
                try {
                    final long ticket =
                            loop.endpoint().request(entry.type, entry.payload, remainingMs, entry.extensions);
                    entry.releaseBody();
                    entry.ticket = ticket;
                    pending.put(ticket, entry);
                } catch (IllegalArgumentException e) {
                    entry.finishLocally(0, null, Resource.PEER_FRAME_SIZE);
                }
            }
        }

        @Override
        public void abandon() {
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        }
    }

    private final class RespondCommand implements EngineCommand {
        private final IncomingState state;
        private final int status;
        private final byte[] body;
        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "respond clones the body before queuing; this command exclusively owns that copy.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        RespondCommand(
                final IncomingState state,
                final int status,
                final byte[] body,
                final ResultCompletion<ResponseAcceptance> result) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.result = result;
        }

        @Override
        public void execute(final LoopEvents loop) {
            ResponseAcceptance acceptance;
            boolean accepted = false;
            try {
                if (state.responded) {
                    acceptance = ResponseAcceptance.alreadyResponded();
                } else if (loop.endpoint().respond(state.streamId, status, body)) {
                    state.responded = true;
                    accepted = true;
                    acceptance = ResponseAcceptance.accepted();
                } else {
                    acceptance = ResponseAcceptance.requestEnded();
                    returnIncoming(state);
                }
            } catch (IllegalArgumentException e) {
                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;
                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            }
            if (accepted) {
                holdBytes(state.streamId, Resource.RESPONSE_BYTES, body.length);
            } else {
                params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            }
            state.stopResponding();
            if (accepted) {
                finishIncoming(state, RequestEnd.responseAccepted());
            }
            result.complete(acceptance);
        }

        @Override
        public void abandon() {
            params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            state.stopResponding();
            result.complete(ResponseAcceptance.requestEnded());
        }
    }
}
