package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.EventLoop;
import io.netty.channel.FixedRecvByteBufAllocator;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ChannelSetup {
    private final EngineState state;
    private final ConnectionParams params;
    private final EventLoop eventLoop;
    private final ConnectionTeardown teardown;
    private final ConnectionCommands commands;
    private final ConnectTargets targets;
    private final ClientConnect connect;
    private final EarlyRequests early;
    private final RequestBudgets requestBudgets;
    private final ConnectionPreparation preparing;
    private final LoopEvents events;

    ChannelSetup(
            final EngineState state,
            final ConnectionParams params,
            final ConnectionTeardown teardown,
            final ConnectionCommands commands,
            final EarlyRequests early,
            final RequestBudgets requestBudgets,
            final ConnectionPreparation preparing,
            final LoopEvents events) {
        this.state = state;
        this.params = params;
        this.eventLoop = params.eventLoop();
        this.teardown = teardown;
        this.commands = commands;
        this.targets = new ConnectTargets(params);
        this.connect = new ClientConnect(state, params, teardown, this, targets);
        this.early = early;
        this.requestBudgets = requestBudgets;
        this.preparing = preparing;
        this.events = events;
    }

    void installChannel(final StrandChannel installed) {
        final int chunk = params.packetBufferSize(EngineState.READ_CHUNK_BYTES);
        installed.config().setAllocator(params.allocator);
        installed.config().setRecvByteBufAllocator(new FixedRecvByteBufAllocator(chunk));
        installed.pipeline().addLast(new Handler());
        installed.closeFuture().addListener(future -> {
            if (installed.equals(state.currentChannel())) {
                teardown.onChannelClosed();
            }
        });
    }

    void setupFailed(final Throwable cause) {
        final Runnable fail = () -> teardown.failSetup(cause);
        if (eventLoop.inEventLoop()) {
            fail.run();
        } else {
            state.runOnLoop(fail);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @Nullable
    ChannelFuture registerChannel(final StrandChannel current) {
        ChannelFuture registration = null;
        try {
            final ChannelFuture requested = eventLoop.register(current);
            if (requested.isDone() && !requested.isSuccess()) {
                setupFailed(requested.cause());
            } else {
                registration = requested;
            }
        } catch (RuntimeException e) {
            setupFailed(e);
        }
        return registration;
    }

    @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
    void armPreparationTimer() {
        final long remaining = Math.max(0, params.prepareByNanos - params.nanoTime());
        try {
            eventLoop.schedule(
                    () -> {
                        if (state.activeLoop() == null && state.isPreparing()) {
                            final PreparationDeadlineExceededException deadline =
                                    new PreparationDeadlineExceededException();
                            setupFailed(deadline);
                        }
                    },
                    remaining / EngineState.NANOS_PER_MILLI + 1,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException | Error ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    void startClient(final InetSocketAddress target) {
        connect.startClient(target);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void startServer() {
        final StrandChannel accepted = state.currentChannel();
        try {
            accepted.config().setTcpNoDelay(true);
            armPreparationTimer();
            final ChannelFuture registration = registerChannel(accepted);
            if (registration != null) {
                registration.addListener((ChannelFutureListener) future -> {
                    if (!future.isSuccess()) {
                        setupFailed(future.cause());
                    }
                });
            }
        } catch (RuntimeException | Error e) {
            setupFailed(e);
        }
    }

    void cancelAttempt() {
        state.runOnLoop(() -> {
            if (!state.isPreparing()) {
                return;
            }
            if (state.activeLoop() == null) {
                setupFailed(new ConnectionAttemptCancelledException());
            } else {
                commands.submit(new CancelAttemptCommand());
            }
        });
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void onActive() {
        if (state.isStopped() || state.activeLoop() != null) {
            return;
        }
        targets.settle();
        try {
            state.setStage(
                    params.hasTls()
                            ? PreparationStage.SECURITY
                            : params.isWebSocketTransport() ? PreparationStage.UPGRADE : PreparationStage.HELLO);
            final ConnectionLoop created =
                    new ConnectionLoop(state, params, early, requestBudgets, commands, teardown, preparing, events);
            state.setActive(created);
            created.drive();
        } catch (IOException | RuntimeException e) {
            teardown.failActivation(e);
        }
    }

    private void onRead(final ByteBuf buffer) {
        final ConnectionLoop current = state.activeLoop();
        if (current == null || state.isStopped()) {
            return;
        }
        final byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        current.accept(bytes);
    }

    private void onException(final Throwable cause) {
        final ConnectionLoop current = state.activeLoop();
        if (current == null) {
            setupFailed(cause);
            return;
        }
        current.transportFailed(cause);
        current.drive();
        teardown.closeChannel();
    }

    private final class Handler extends ChannelInboundHandlerAdapter {

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            onActive();
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, final Object message) {
            try {
                if (message instanceof ByteBuf) {
                    onRead((ByteBuf) message);
                }
            } finally {
                ReferenceCountUtil.release(message);
            }
        }

        @Override
        public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
            if (ctx.channel().equals(state.getChannel())) {
                onException(cause);
            }
        }
    }

    private static final class CancelAttemptCommand implements LoopCommand {
        @Override
        public void execute(final ConnectionLoop loop) {
            loop.cancelAttempt();
        }

        @Override
        public void abandon() {}
    }
}
