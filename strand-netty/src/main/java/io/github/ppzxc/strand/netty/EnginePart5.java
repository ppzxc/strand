package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart5 extends EnginePart4 {
    EnginePart5(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void setupFailed(final Throwable cause) {
        final Runnable fail = () -> {
            if (connectFailure == null) {
                connectFailure = cause;
                finalNotice = CloseNotice.disconnected(cause);
            }
            closeChannel();
        };
        if (loop.inEventLoop()) {
            fail.run();
        } else {
            runOnLoop(fail);
        }
    }

    void onException(final Throwable cause) {
        final ConnectionEngine.EngineLoop current = active;
        if (current == null) {
            setupFailed(cause);
            return;
        }
        current.transportFailed(cause);
        current.drive();
        closeChannel();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @Nullable
    ChannelFuture registerChannel(final StrandChannel current) {
        ChannelFuture registration = null;
        try {
            registration = loop.register(current);
        } catch (RuntimeException e) {
            setupFailed(e);
        }
        return registration;
    }

    @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
    void armPreparationTimer() {
        final long remaining = Math.max(0, connectionParams.prepareByNanos - connectionParams.nanoTime());
        try {
            loop.schedule(
                    () -> {
                        if (active == null && preparation.isPreparing()) {
                            final PreparationDeadlineExceededException deadline =
                                    new PreparationDeadlineExceededException();
                            setupFailed(deadline);
                        }
                    },
                    remaining / NANOS_PER_MILLI + 1,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    void publishReady(final ConnectionEngine.EngineLoop loop, final @Nullable RequestHandler handler) {
        incoming.useHandler(handler);
        confirmAttempt();
        releasePreparingSlot();
        completeReleased();
        notifyReady(loop);
        incoming.replayEarly(loop);
    }

    void startServer() {
        armPreparationTimer();
        final ChannelFuture registration = registerChannel(Objects.requireNonNull(channel.get()));
        if (registration != null) {
            registration.addListener((ChannelFutureListener) future -> {
                if (!future.isSuccess()) {
                    setupFailed(future.cause());
                }
            });
        }
    }

    void activate(final ConnectionEngine.EngineLoop loop, final @Nullable RequestHandler handler) {
        if (preparation.finish()) {
            publishReady(loop, handler);
        }
    }
}
