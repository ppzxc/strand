package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.EventLoop;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ConnectionTeardown {
    private final EngineState state;
    private final ConnectionParams params;
    private final EventLoop eventLoop;
    private final ConnectionCommands commands;
    private final OutgoingRequests outgoing;
    private final IncomingRequests incoming;
    private final EarlyRequests early;
    private final RequestBudgets requestBudgets;
    private final ConnectionPreparation preparing;
    private final ResultCompletion<CloseNotice> closeCompletion;
    private final AtomicBoolean tornDown = new AtomicBoolean();
    private CloseNotice finalNotice = CloseNotice.disconnected(null);
    private @Nullable Throwable connectFailure;

    ConnectionTeardown(
            final EngineState state,
            final ConnectionParams params,
            final ConnectionCommands commands,
            final OutgoingRequests outgoing,
            final IncomingRequests incoming,
            final EarlyRequests early,
            final RequestBudgets requestBudgets,
            final ConnectionPreparation preparing) {
        this.state = state;
        this.params = params;
        this.eventLoop = params.eventLoop();
        this.commands = commands;
        this.outgoing = outgoing;
        this.incoming = incoming;
        this.early = early;
        this.requestBudgets = requestBudgets;
        this.preparing = preparing;
        this.closeCompletion = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget(),
                new ObservationBudget(EngineState.NOTICE_SLOTS));
    }

    Result<CloseNotice> closed() {
        return closeCompletion;
    }

    void setFinalNotice(final CloseNotice notice) {
        finalNotice = notice;
    }

    boolean attemptEnded() {
        return connectFailure != null || tornDown.get();
    }

    void failSetup(final Throwable cause) {
        if (connectFailure == null) {
            connectFailure = cause;
            finalNotice = CloseNotice.disconnected(cause);
        }
        closeChannel();
    }

    void failActivation(final Throwable cause) {
        connectFailure = cause;
        finalNotice = CloseNotice.disconnected(cause);
        closeChannel();
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    void closeChannel() {
        final StrandChannel current = state.currentChannel();
        if (current.isRegistered()) {
            current.close();
        } else {
            current.unsafe().closeForcibly();
            onChannelClosed();
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void onChannelClosed() {
        if (!tornDown.compareAndSet(false, true)) {
            return;
        }
        Throwable fatal = null;
        try {
            final ConnectionEngine.EngineLoop current = state.activeLoop();
            if (current != null) {
                current.channelClosed();
            }
        } catch (RuntimeException e) {
            fatal = e;
        } finally {
            state.markStopped();
            try {
                commands.abandonRemaining();
                outgoing.failAll();
                incoming.endAll();
                final Throwable cause = fatal != null ? fatal : connectFailure;
                preparing.failPreparation(
                        state.getStage(), cause != null ? cause : new IllegalStateException("연결이 준비 중에 끝났다"));
            } finally {
                state.runOnLoop(this::complete);
            }
        }
    }

    private void complete() {
        if (state.currentChannel().socketHeld() && !eventLoop.isShuttingDown()) {
            try {
                eventLoop
                        .schedule(this::complete, EngineState.WRITE_RETRY_NANOS, TimeUnit.NANOSECONDS)
                        .addListener(timer -> {
                            if (timer.isCancelled()) {
                                finishClosed();
                            }
                        });
                return;
            } catch (RejectedExecutionException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
        finishClosed();
    }

    private void finishClosed() {
        releaseSlots();
        preparing.completeReleased();
        closeCompletion.complete(finalNotice);
        params.terminate();
    }

    private void releaseSlots() {
        early.drop(false);
        requestBudgets.returnAllHeldBytes();
        params.releaseAllPreparationBytes();
        ConnectionAdmission.releaseProgress(params.budgets(), params.space, ConnectionAdmission.progressKinds().length);
        params.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        preparing.releasePreparingSlot();
    }
}
