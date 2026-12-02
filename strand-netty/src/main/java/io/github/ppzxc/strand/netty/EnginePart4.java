package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal ConnectionBudgets, ProgressSpace, StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EnginePart4 extends EngineRequest {
    EnginePart4(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    static @Nullable Resource admitTotal(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource denied;
        if (budgets.tryReserveOwner(Resource.TOTAL_CONNECTIONS, 1)) {
            denied = reserveProgress(budgets, space);
            releaseAdmission(budgets, denied);
        } else {
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
            denied = Resource.TOTAL_CONNECTIONS;
        }
        return denied;
    }

    void finishClosed() {
        releaseSlots();
        completeReleased();
        closeCompletion.complete(finalNotice);
        connectionParams.terminate();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Every request-handler failure must become an internal response and still release the handler slot.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void runHandler(final IncomingRequest request, final RequestHandler handler) {
        try {
            if (request.ended().isDone() || stopped.get()) {
                return;
            }
            handler.handle(request);
        } catch (Throwable t) {
            diagnoseHandlerFailure(request, t);
            request.respond(Status.INTERNAL, ConnectionEngine.EMPTY);
        } finally {
            request.state().handlerSettled();
            returnIncomingBytes(request.state());
            connectionParams.budgets().release(Resource.HANDLER_TASKS, 1);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Every failure while closing the channel must still abandon commands and finish preparation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void onChannelClosed() {
        if (!tornDown.compareAndSet(false, true)) {
            return;
        }
        Throwable fatal = null;
        try {
            final ConnectionEngine.EngineLoop current = active;
            if (current != null) {
                current.channelClosed();
            }
        } catch (RuntimeException e) {
            fatal = e;
        } finally {
            stopped.set(true);
            try {
                abandonRemaining();
                failLeftovers();
                final Throwable cause = fatal != null ? fatal : connectFailure;
                failPreparation(stage, cause != null ? cause : new IllegalStateException("연결이 준비 중에 끝났다"));
            } finally {
                runOnLoop(this::complete);
            }
        }
    }

    static @Nullable Resource admit(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource denied;
        if (budgets.tryReserveOwner(Resource.PREPARING_CONNECTIONS, 1)) {
            denied = admitTotal(budgets, space);
        } else {
            denied = Resource.PREPARING_CONNECTIONS;
        }
        return denied;
    }

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "A rejected retry means the event loop is stopping; completion runs immediately after the catch.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason = "A rejected retry means the event loop is stopping; completion runs immediately after the catch.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void complete() {
        if (Objects.requireNonNull(channel.get()).socketHeld() && !loop.isShuttingDown()) {
            try {
                loop.schedule(this::complete, WRITE_RETRY_NANOS, TimeUnit.NANOSECONDS)
                        .addListener(timer -> {
                            if (timer.isCancelled()) {
                                finishClosed();
                            }
                        });
                return;
            } catch (RejectedExecutionException e) {
            }
        }
        finishClosed();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Every failure while scheduling a request handler must release the reservation and refuse the stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void deliverPreparedRequest(
            final ConnectionEngine.EngineLoop loop,
            final Event event,
            final long streamId,
            final byte[] body,
            final byte[] wireExtensions,
            final RequestHandler handler,
            final long bytes) {
        final ResultCompletion<RequestEnd> ended = new ResultCompletion<>(
                connectionParams.executor,
                connectionParams.budgets().observationBudget(),
                connectionParams.budgets().ownerObservationBudget());
        final IncomingState state = new IncomingState(streamId, bytes, ended);
        final IncomingRequest request = new IncomingRequest(
                (ConnectionEngine) this, facade, state, event.type(), Extensions.fromWire(wireExtensions), body, ended);
        incoming.put(streamId, request);
        try {
            connectionParams.executeConnection(() -> runHandler(request, handler));
        } catch (RuntimeException | Error e) {
            incoming.remove(streamId);
            state.handlerSettled();
            returnIncoming(state);
            connectionParams.budgets().release(Resource.HANDLER_TASKS, 1);
            loop.endpoint().refuseRequest(streamId);
        }
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "Channel closure is observed by the installed channel close callback, which completes transport cleanup.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void closeChannel() {
        final StrandChannel current = Objects.requireNonNull(channel.get());
        if (current.isRegistered()) {
            current.close();
        } else {
            current.unsafe().closeForcibly();
            onChannelClosed();
        }
    }

    void acceptPreparedRequest(
            final ConnectionEngine.EngineLoop loop,
            final Event event,
            final long streamId,
            final byte[] body,
            final byte[] wireExtensions,
            final RequestHandler handler) {
        final long bytes = (long) body.length + wireExtensions.length;
        if (reserveIncoming(bytes)) {
            deliverPreparedRequest(loop, event, streamId, body, wireExtensions, handler, bytes);
        } else {
            loop.endpoint().refuseRequest(streamId);
        }
    }
}
