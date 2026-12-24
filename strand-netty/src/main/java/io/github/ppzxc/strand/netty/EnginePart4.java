package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart4 extends EngineRequest {
    EnginePart4(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void finishClosed() {
        releaseSlots();
        preparing.completeReleased();
        closeCompletion.complete(finalNotice);
        connectionParams.terminate();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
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
                commands.abandonRemaining();
                failLeftovers();
                final Throwable cause = fatal != null ? fatal : connectFailure;
                preparing.failPreparation(stage, cause != null ? cause : new IllegalStateException("연결이 준비 중에 끝났다"));
            } finally {
                runOnLoop(this::complete);
            }
        }
    }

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
            } catch (RejectedExecutionException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
        finishClosed();
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    void closeChannel() {
        final StrandChannel current = Objects.requireNonNull(channel.get());
        if (current.isRegistered()) {
            current.close();
        } else {
            current.unsafe().closeForcibly();
            onChannelClosed();
        }
    }
}
