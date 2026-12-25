package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.net.SocketAddress;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NettyStrandServer {
    private static final long ACCEPT_PAUSE_MS = 1_000;

    private final CommonSettings.Common common;
    private final CredentialVerifier verifier;
    private final @Nullable RequestHandler handler;
    private final @Nullable ConnectionHandlerFactory factory;
    private final @Nullable Consumer<PreparationFailure> failureListener;
    private final UnreleasedHandlers unreleased = new UnreleasedHandlers();
    private final OwnerShutdown lifecycle;

    private NettyStrandServer(
            final CommonSettings.Common common,
            final CredentialVerifier verifier,
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable Consumer<PreparationFailure> failureListener) {
        this.common = common;
        this.verifier = verifier;
        this.handler = handler;
        this.factory = factory;
        this.failureListener = failureListener;
        this.lifecycle = common.newOwnerShutdown(unreleased);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable CredentialVerifier verifier;
        private @Nullable RequestHandler requestHandler;
        private @Nullable ConnectionHandlerFactory factory;
        private @Nullable Consumer<PreparationFailure> failureListener;

        private Builder() {
            super();
        }

        @Override
        Builder self() {
            return this;
        }

        @Override
        void collectMissing(final List<String> missing) {
            if (verifier == null) {
                missing.add("authenticate");
            }
            if (requestHandler == null && factory == null) {
                missing.add("handler 또는 handlerFactory");
            }
        }

        @CanIgnoreReturnValue
        public Builder authenticate(final CredentialVerifier value) {
            this.verifier = Objects.requireNonNull(value, "authenticate");
            return this;
        }

        @CanIgnoreReturnValue
        public Builder handler(final RequestHandler value) {
            this.requestHandler = Objects.requireNonNull(value, "handler");
            return this;
        }

        @CanIgnoreReturnValue
        public Builder handlerFactory(final ConnectionHandlerFactory value) {
            this.factory = Objects.requireNonNull(value, "handlerFactory");
            return this;
        }

        @CanIgnoreReturnValue
        public Builder onConnectionFailure(final Consumer<PreparationFailure> value) {
            this.failureListener = Objects.requireNonNull(value, "onConnectionFailure");
            return this;
        }

        public NettyStrandServer build() {
            if (requestHandler != null && factory != null) {
                throw new IllegalArgumentException("handler와 handlerFactory는 함께 쓸 수 없다");
            }
            final Common common = validate();
            return new NettyStrandServer(
                    common, Objects.requireNonNull(verifier), requestHandler, factory, failureListener);
        }
    }

    public Future<Listener> listen(final SocketAddress address) {
        return listen(address, Transport.tcp());
    }

    public Future<Listener> listen(final SocketAddress address, final Transport transport) {
        return new Admission(address, transport).listen();
    }

    final class Admission {
        private final SocketAddress address;
        private final Transport transport;

        Admission(final SocketAddress address, final Transport transport) {
            this.address = address;
            this.transport = transport;
        }

        @SuppressWarnings({"FutureReturnValueIgnored", "PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
        private Future<Listener> listen() {
            final SocketAddress address = this.address;
            final Transport transport = this.transport;
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(transport, "transport");
            if (!transport.headers().isEmpty()) {
                throw new IllegalArgumentException("헤더는 클라이언트의 업그레이드 요청에만 쓴다. 리스너의 전송에는 더할 수 없다");
            }
            if (transport.isWebSocket()) {
                WireFactory.requireCodec();
            }
            final EventLoop loop = common.nextEventLoop();
            final Promise<Listener> promise = new DefaultPromise<>(NettyResults.callbackExecutor(loop));
            final StrandServerChannel server = new StrandServerChannel();
            final Listener listener = new Listener(server, loop);
            final boolean didRegister = lifecycle.register(listener);
            if (!didRegister) {
                listener.close();
                promise.tryFailure(new IllegalStateException("전체 종료를 시작해 새 리스닝을 받지 않는다"));
            }
            if (didRegister) {
                try {
                    server.config().setOption(ChannelOption.SO_REUSEADDR, true);
                    server.pipeline().addLast(new Acceptor(transport));
                    final ChannelFuture registration = loop.register(server);
                    if (registration.isDone()) {
                        bind(registration, listener, promise);
                    } else {
                        registration.addListener(
                                (ChannelFutureListener) registered -> bind(registered, listener, promise));
                    }
                } catch (RuntimeException e) {
                    listener.close();
                    promise.tryFailure(e);
                }
            }
            return promise;
        }

        private void bind(final ChannelFuture registered, final Listener listener, final Promise<Listener> promise) {
            if (registered.isSuccess()) {
                registered.channel().bind(address).addListener((ChannelFutureListener)
                        bound -> completeListen(bound, listener, promise));
            } else {
                listener.close();
                promise.tryFailure(registered.cause());
            }
        }

        private void completeListen(
                final ChannelFuture bound, final Listener listener, final Promise<Listener> promise) {
            if (bound.isSuccess()) {
                listener.bound();
                if (!promise.trySuccess(listener)) {
                    listener.close();
                }
            } else {
                listener.close();
                promise.tryFailure(bound.cause());
            }
        }

        final class Acceptor extends ChannelInboundHandlerAdapter {
            private final Transport transport;

            Acceptor() {
                this(Transport.tcp());
            }

            Acceptor(final Transport transport) {
                super();
                this.transport = transport;
            }

            @SuppressWarnings("PMD.AvoidCatchingGenericException")
            @Override
            public void channelRead(final ChannelHandlerContext ctx, final Object message) {
                final StrandChannel accepted = (StrandChannel) message;
                if (!ctx.channel().isOpen()) {
                    accepted.unsafe().closeForcibly();
                    return;
                }
                try {
                    admit(accepted, transport);
                } catch (RuntimeException e) {
                    accepted.unsafe().closeForcibly();
                }
            }

            @Override
            public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
                final Channel listening = ctx.channel();
                if (listening.config().isAutoRead()) {
                    listening.config().setAutoRead(false);
                    listening
                            .eventLoop()
                            .schedule(() -> {}, ACCEPT_PAUSE_MS, TimeUnit.MILLISECONDS)
                            .addListener(pause -> {
                                if (pause.isSuccess() && listening.isOpen()) {
                                    listening.config().setAutoRead(true);
                                }
                            });
                }
            }
        }

        @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
        private void admit(final StrandChannel channel, final Transport transport) {
            final long now = common.nanoTime();
            final SocketAddress remote = Objects.requireNonNull(channel.remoteAddress());
            final ConnectionBudgets budgets = common.newConnectionBudgets();
            final Resource denied = ConnectionAdmission.admit(budgets, common.space);
            if (denied != null) {
                channel.unsafe().closeForcibly();
                report(new PreparationFailure(
                        remote, PreparationStage.CONNECTION, new ResourceExhaustedException(denied)));
            }
            if (denied == null) {
                final EventLoop loop = common.nextEventLoop();
                final ConnectionParams params = new ConnectionParams(
                        ConnectionAssemblies.join(
                                ConnectionAssemblies.core(
                                        ConnectionParams.Role.SERVER,
                                        common.endpointConfig(),
                                        remote,
                                        loop,
                                        new SerialExecutor(common.executor),
                                        common.executor,
                                        budgets,
                                        common.space,
                                        common.nanoClock),
                                ConnectionAssemblies.tail(
                                        new ConnectionParams.PreparationObserver() {
                                            @Override
                                            public void ready(NettyStrandConnection connection) {}

                                            @Override
                                            public void failed(final PreparationFailure failure) {
                                                deliver(failure);
                                            }

                                            @Override
                                            public void rejected(PreparationFailure failure) {}
                                        },
                                        handler,
                                        factory,
                                        verifier,
                                        common.tls(null, 0),
                                        common.allocator)),
                        common.maxFrameSize,
                        common.deadlineAt(now),
                        common.closeFinishNanos,
                        common.writeQueueBytes);
                params.configureServer(unreleased, transport);
                final NettyStrandConnection connection = new NettyStrandConnection(params, channel);
                params.onTerminated(() -> lifecycle.unregister(connection));
                final boolean registered = lifecycle.register(connection);
                if (!registered) {
                    ConnectionAdmission.cancelAdmission(budgets, common.space);
                    channel.unsafe().closeForcibly();
                }
                if (registered) {
                    try {
                        channel.config().setTcpNoDelay(true);
                        connection.startServer();
                    } catch (RuntimeException | Error e) {
                        lifecycle.unregister(connection);
                        ConnectionAdmission.cancelAdmission(budgets, common.space);
                        throw e;
                    }
                }
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void report(final PreparationFailure failure) {
            try {
                common.execute(() -> deliver(failure));
            } catch (RuntimeException ignored) {
                IgnoredFailure.acknowledge();
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void deliver(final PreparationFailure failure) {
            final Consumer<PreparationFailure> listener = failureListener;
            if (listener == null) {
                return;
            }
            try {
                listener.accept(failure);
            } catch (RuntimeException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
    }

    public List<UnreleasedHandler> unreleasedHandlers() {
        return unreleased.snapshot();
    }

    public ResourceUsage resourceUsage(final Resource resource) {
        return common.resourceUsage(resource);
    }

    public Future<@Nullable Void> shutdown() {
        return lifecycle.shutdown();
    }

    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    public Future<@Nullable Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
