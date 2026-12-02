package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

/** Incoming requests and the handler task that serves them. */
@NullMarked
class EngineIngress extends EnginePrep {
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.nio");

    EngineIngress(final NioStrandConnection facade, final ConnectionParams params) {
        super(facade, params);
    }

    @Override
    final void deliverEarly(final LoopEvents loop, final Event event) {
        final long streamId = event.streamId();
        final byte[] body = event.body();
        final byte[] wireExtensions = event.extensions();
        if (handlerPrepared.get()) {
            final RequestHandler handler = activeHandler.get();
            final long bytes = (long) body.length + wireExtensions.length;
            if (handler == null) {
                loop.endpoint().respond(streamId, Status.UNIMPLEMENTED, EMPTY);
            } else if (reserveIncoming(bytes)) {
                acceptIncoming(loop, event, handler, bytes, wireExtensions, body);
            } else {
                loop.endpoint().refuseRequest(streamId);
            }
        } else {
            final long cost = (long) body.length + wireExtensions.length + EARLY_OVERHEAD;
            if (preparation.isPreparing() && params.budgets().tryReserve(Resource.PREPARATION_BYTES, cost)) {
                earlyRequests.add(event);
            } else {
                loop.endpoint().refuseRequest(streamId);
            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A handler scheduling failure removes the incoming request and refuses it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void acceptIncoming(
            final LoopEvents loop,
            final Event event,
            final RequestHandler handler,
            final long bytes,
            final byte[] wireExtensions,
            final byte[] body) {
        final long streamId = event.streamId();
        final ResultCompletion<RequestEnd> ended = new ResultCompletion<>(
                params.executor(),
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final IncomingState state = new IncomingState(streamId, bytes, ended);
        final IncomingRequest request = new IncomingRequest(
                (ConnectionEngine) this, facade, state, event.type(), Extensions.fromWire(wireExtensions), body, ended);
        incoming.put(streamId, request);
        try {
            params.executeConnection(() -> runHandler(request, handler));
        } catch (RuntimeException | Error e) {
            incoming.remove(streamId);
            state.handlerSettled();
            returnIncoming(state);
            params.budgets().release(Resource.HANDLER_TASKS, 1);
            loop.endpoint().refuseRequest(streamId);
        }
    }

    final void onRequestReset(final Event event) {
        if (earlyRequests.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                params.budgets()
                        .release(
                                Resource.PREPARATION_BYTES,
                                (long) early.body().length + early.extensions().length + EARLY_OVERHEAD);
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

    final boolean reserveIncoming(final long bytes) {
        boolean reserved = false;
        if (params.budgets().tryReserve(Resource.INCOMING_REQUESTS, 1)) {
            reserved = reserveIncomingPayload(bytes);
            if (!reserved) {
                params.budgets().release(Resource.INCOMING_REQUESTS, 1);
            }
        }
        return reserved;
    }

    private boolean reserveIncomingPayload(final long bytes) {
        boolean reserved = false;
        if (params.budgets().tryReserve(Resource.INCOMING_BYTES, bytes)) {
            if (params.budgets().tryReserve(Resource.HANDLER_TASKS, 1)) {
                reserved = true;
            } else {
                params.budgets().release(Resource.INCOMING_BYTES, bytes);
            }
        }
        return reserved;
    }

    final void returnIncoming(final IncomingState state) {
        if (state.claimCountReturn()) {
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
        }
        if (state.claimBytesReturn()) {
            params.budgets().release(Resource.INCOMING_BYTES, state.reservedBytes);
        }
    }

    final void finishIncoming(final IncomingState state, final RequestEnd end) {
        incoming.remove(state.streamId);
        returnIncoming(state);
        state.finish(end);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A request-handler failure becomes an internal response and still settles the handler task.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void runHandler(final IncomingRequest request, final RequestHandler handler) {
        try {
            if (request.ended().isDone() || stopped.get()) {
                return;
            }
            handler.handle(request);
        } catch (Throwable t) {
            diagnoseHandlerFailure(request, t);
            request.respond(Status.INTERNAL, EMPTY);
        } finally {
            request.state().handlerSettled();
            if (request.state().claimBytesReturn()) {
                params.budgets().release(Resource.INCOMING_BYTES, request.state().reservedBytes);
            }
            params.budgets().release(Resource.HANDLER_TASKS, 1);
        }
    }

    @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Logging is best effort and must not replace the original handler failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Logging a handler failure must not replace the original failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        try {
            if (LOGGER.isLoggable(Level.WARNING)) {
                LOGGER.log(Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitizedFailure(failure));
            }
        } catch (RuntimeException ignored) {

        }
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each Throwable cause needs an independent sanitized copy to preserve the cause chain.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Throwable sanitizedFailure(final Throwable failure) {
        final Throwable copy = new Throwable(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        Throwable tail = copy;
        for (Throwable cause = failure.getCause(); cause != null && !seen.contains(cause); cause = cause.getCause()) {
            seen.add(cause);
            final Throwable causeCopy = new Throwable(cause.getClass().getName());
            causeCopy.setStackTrace(cause.getStackTrace());
            tail.initCause(causeCopy);
            tail = causeCopy;
        }
        return copy;
    }
}
