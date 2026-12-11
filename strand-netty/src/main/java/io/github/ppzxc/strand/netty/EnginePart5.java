package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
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

    void onRequestReceived(final ConnectionEngine.EngineLoop loop, final Event event) {
        final long streamId = event.streamId();
        final byte[] body = event.body();
        final byte[] wireExtensions = event.extensions();
        if (handlerPrepared.get()) {
            final RequestHandler handler = activeHandler.get();
            if (handler == null) {
                loop.endpoint().respond(streamId, Status.UNIMPLEMENTED, ConnectionEngine.EMPTY);
            } else {
                acceptPreparedRequest(loop, event, streamId, body, wireExtensions, handler);
            }
        } else {
            if (!holdEarlyRequest(event)) {
                loop.endpoint().refuseRequest(streamId);
            }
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

    @SuppressWarnings({
        "FutureReturnValueIgnored",
        "PMD.AvoidCatchingGenericException"
    })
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
            // A rejected deadline timer means the loop is stopping; close handles it.
        }
    }

    void publishReady(final ConnectionEngine.EngineLoop loop, final @Nullable RequestHandler handler) {
        activeHandler.set(handler);
        handlerPrepared.set(true);
        confirmAttempt();
        releasePreparingSlot();
        completeReleased();
        notifyReady(loop);
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            connectionParams.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            onRequestReceived(loop, early);
        }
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
