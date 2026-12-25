package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class IncomingRequests {
    private final EngineState state;
    private final NettyStrandConnection facade;
    private final ConnectionParams params;
    private final RequestBudgets budgets;
    private final ConnectionCommands commands;
    private final EarlyRequests early;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    private final Map<Long, IncomingRequest> incoming = new HashMap<>();

    private final AtomicReference<@Nullable RequestHandler> activeHandler = new AtomicReference<>();
    private final AtomicBoolean handlerPrepared = new AtomicBoolean();

    IncomingRequests(
            final EngineState state,
            final NettyStrandConnection facade,
            final ConnectionParams params,
            final RequestBudgets budgets,
            final ConnectionCommands commands,
            final EarlyRequests early) {
        this.state = state;
        this.facade = facade;
        this.params = params;
        this.budgets = budgets;
        this.commands = commands;
        this.early = early;
    }

    void useHandler(final @Nullable RequestHandler handler) {
        activeHandler.set(handler);
        handlerPrepared.set(true);
    }

    void replayEarly(final ConnectionLoop loop) {
        for (EarlyRequest held = early.next(); held != null; held = early.next()) {
            onRequestReceived(loop, held.event(), held.receivedAtNanos());
        }
    }

    void onRequestReceived(final ConnectionLoop loop, final Event event, final long receivedAtNanos) {
        final long streamId = event.streamId();
        final byte[] body = event.body();
        final byte[] wireExtensions = event.extensions();
        if (handlerPrepared.get()) {
            final RequestHandler handler = activeHandler.get();
            if (handler == null) {
                loop.endpoint().respond(streamId, Status.UNIMPLEMENTED, ConnectionEngine.EMPTY);
            } else {
                acceptPreparedRequest(loop, event, receivedAtNanos, streamId, body, wireExtensions, handler);
            }
        } else {
            if (!early.hold(event, receivedAtNanos)) {
                loop.endpoint().refuseRequest(streamId);
            }
        }
    }

    void onRequestReset(final Event event) {
        if (early.forget(event)) {
            return;
        }
        final IncomingRequest request = incoming.get(event.streamId());
        if (request != null) {
            finishIncoming(
                    request.state(), RequestEnd.peerReset(event.resetErrorCode().getAsLong()));
        }
    }

    Result<ResponseAcceptance> respond(final IncomingRequest request, final int status, final byte[] body) {
        final IncomingState incomingState = request.state();
        final ResultCompletion<ResponseAcceptance> result = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final ResponseAcceptance ended = incomingState.endedAcceptance();
        if (ended != null) {
            result.complete(ended);
        } else if (incomingState.tryStartResponding()) {
            if (params.budgets().tryReserve(Resource.RESPONSE_BYTES, body.length)) {
                commands.submit(new RespondCommand(incomingState, status, body.clone(), result));
            } else {
                incomingState.stopResponding();
                final ResponseAcceptance nowEnded = incomingState.endedAcceptance();
                result.complete(
                        nowEnded != null ? nowEnded : ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            }
        } else {
            result.complete(ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
        }
        return result;
    }

    void endAll() {
        new ArrayList<>(incoming.values())
                .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
    }

    private void finishIncoming(final IncomingState incomingState, final RequestEnd end) {
        incoming.remove(incomingState.streamId);
        budgets.returnIncoming(incomingState);
        incomingState.finish(end);
    }

    private void acceptPreparedRequest(
            final ConnectionLoop loop,
            final Event event,
            final long receivedAtNanos,
            final long streamId,
            final byte[] body,
            final byte[] wireExtensions,
            final RequestHandler handler) {
        final long bytes = (long) body.length + wireExtensions.length;
        if (budgets.reserveIncoming(bytes)) {
            deliverPreparedRequest(loop, event, receivedAtNanos, streamId, body, wireExtensions, handler, bytes);
        } else {
            loop.endpoint().refuseRequest(streamId);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void deliverPreparedRequest(
            final ConnectionLoop loop,
            final Event event,
            final long receivedAtNanos,
            final long streamId,
            final byte[] body,
            final byte[] wireExtensions,
            final RequestHandler handler,
            final long bytes) {
        final ResultCompletion<RequestEnd> ended = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final IncomingState incomingState = new IncomingState(streamId, bytes, ended);
        final IncomingRequest request = new IncomingRequest(
                this,
                facade,
                incomingState,
                event.type(),
                Extensions.fromWire(wireExtensions),
                body,
                ended,
                () -> params.nanoTime() - receivedAtNanos);
        incoming.put(streamId, request);
        try {
            params.executeConnection(() -> runHandler(request, handler));
        } catch (RuntimeException | Error e) {
            incoming.remove(streamId);
            incomingState.handlerSettled();
            budgets.returnIncoming(incomingState);
            params.budgets().release(Resource.HANDLER_TASKS, 1);
            loop.endpoint().refuseRequest(streamId);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void runHandler(final IncomingRequest request, final RequestHandler handler) {
        try {
            if (request.ended().isDone() || state.isStopped()) {
                return;
            }
            handler.handle(request);
        } catch (Throwable t) {
            HandlerFailureLog.diagnoseHandlerFailure(request, t);
            commands.submit(new HandlerFailureCommand(request.state()));
            try {
                params.handlerFailed(request, t);
            } catch (Throwable ignored) {
                IgnoredFailure.acknowledge();
            }
        } finally {
            request.state().handlerSettled();
            budgets.returnIncomingBytes(request.state());
            params.budgets().release(Resource.HANDLER_TASKS, 1);
        }
    }

    private final class HandlerFailureCommand implements LoopCommand {
        private final IncomingState incomingState;

        HandlerFailureCommand(final IncomingState incomingState) {
            this.incomingState = incomingState;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            if (loop.endpoint().respond(incomingState.streamId, Status.INTERNAL, ConnectionEngine.EMPTY)) {
                incomingState.responded = true;
                finishIncoming(incomingState, RequestEnd.responseAccepted());
            }
        }

        @Override
        public void abandon() {}
    }

    private final class RespondCommand implements LoopCommand {
        private final IncomingState incomingState;
        private final int status;

        private final byte[] body;

        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        RespondCommand(
                final IncomingState incomingState,
                final int status,
                final byte[] body,
                final ResultCompletion<ResponseAcceptance> result) {
            this.incomingState = incomingState;
            this.status = status;
            this.body = body;
            this.result = result;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            ResponseAcceptance acceptance = null;
            boolean accepted = false;
            try {
                if (incomingState.responded) {
                    acceptance = ResponseAcceptance.alreadyResponded();
                } else if (loop.endpoint().respond(incomingState.streamId, status, body)) {
                    incomingState.responded = true;
                    accepted = true;
                    acceptance = ResponseAcceptance.accepted();
                } else {
                    acceptance = ResponseAcceptance.requestEnded();
                    budgets.returnIncoming(incomingState);
                }
            } catch (IllegalArgumentException e) {
                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;
                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            } finally {
                if (acceptance == null) {
                    abandon();
                }
            }
            if (accepted) {
                budgets.holdBytes(incomingState.streamId, Resource.RESPONSE_BYTES, body.length);
            } else {
                params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            }
            incomingState.stopResponding();
            if (accepted) {
                finishIncoming(incomingState, RequestEnd.responseAccepted());
            }
            result.complete(acceptance);
        }

        @Override
        public void abandon() {
            params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            incomingState.stopResponding();
            result.complete(ResponseAcceptance.requestEnded());
        }
    }
}
