package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.WireFactory;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Opens Strand connections over Netty transports.
@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The client opens connections through netty.internal channels, budgets, and the serial executor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class NettyStrandClient {
    private final CommonSettings.Common common;
    private final EndpointConfigSource configSource;
    private final @Nullable RequestHandler handler;
    private final HostResolver resolver;
    private final long credentialBytes;
    private final OwnerShutdown lifecycle;

    private NettyStrandClient(
            final CommonSettings.Common common,
            final EndpointConfigSource configSource,
            final @Nullable RequestHandler handler,
            final HostResolver resolver,
            final long credentialBytes) {
        this.credentialBytes = credentialBytes;
        this.common = common;
        this.configSource = configSource;
        this.handler = handler;
        this.resolver = resolver;
        this.lifecycle = common.newOwnerShutdown(null);
    }

    @FunctionalInterface
    private interface EndpointConfigSource {
        EndpointConfig create();
    }

    /// Creates a builder for a NettyStrandClient.
    public static Builder builder() {
        return new Builder();
    }

    /// Builds a configured NettyStrandClient.
    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable Credentials credentialsValue;
        private @Nullable RequestHandler requestHandler;
        private HostResolver hostResolver = HostResolver.SYSTEM;

        private Builder() {
            super();
        }

        @CanIgnoreReturnValue
        Builder resolver(final HostResolver value) {
            this.hostResolver = Objects.requireNonNull(value, "resolver");
            return this;
        }

        @Override
        Builder self() {
            return this;
        }

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        void collectMissing(List<String> missing) {}

        @CanIgnoreReturnValue
        public Builder credentials(final Credentials value) {
            this.credentialsValue = Objects.requireNonNull(value, "credentials");
            return this;
        }

        @CanIgnoreReturnValue
        public Builder handler(final RequestHandler value) {
            this.requestHandler = Objects.requireNonNull(value, "handler");
            return this;
        }

        public NettyStrandClient build() {
            final Common common = validate();
            final Credentials auth = credentialsValue;
            return new NettyStrandClient(
                    common,
                    () -> {
                        final EndpointConfig config = common.endpointConfig();
                        return auth == null ? config : config.auth(auth.mechanism(), auth.secret());
                    },
                    requestHandler,
                    hostResolver,
                    auth == null ? 0 : auth.mechanism().length() + auth.secret().length);
        }
    }

    /// Connects to an address over TCP.
    public Future<NettyStrandConnection> connect(final SocketAddress address) {
        return connect(address, Transport.tcp());
    }

    /// Connects to an address with the selected transport.
    public Future<NettyStrandConnection> connect(final SocketAddress address, final Transport transport) {
        return connectAttempt(address, transport).result();
    }

    /// Starts a cancellable TCP connection attempt.
    public NettyConnectAttempt connectAttempt(final SocketAddress address) {
        return connectAttempt(address, Transport.tcp());
    }

    /// Starts a cancellable attempt with the selected transport.
    public NettyConnectAttempt connectAttempt(final SocketAddress address, final Transport transport) {
        return new AttemptOpener(address, transport).open();
    }

    private final class AttemptOpener {
        private final SocketAddress address;
        private final Transport transport;

        private AttemptOpener(final SocketAddress address, final Transport transport) {
            this.address = address;
            this.transport = transport;
        }

        @SuppressWarnings("PMD.CloseResource")
        @PolicyException(
                rule = "PMD.CloseResource",
                reason =
                        "The EventLoop belongs to the caller-supplied group and is borrowed for this promise and attempt.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private NettyConnectAttempt open() {
            final SocketAddress address = this.address;
            final Transport transport = this.transport;
            Objects.requireNonNull(transport, "transport");
            if (transport.isWebSocket()) {
                WireFactory.requireCodec();
            }
            Objects.requireNonNull(address, "address");
            if (!(address instanceof InetSocketAddress)) {
                throw new IllegalArgumentException("TCP 주소(InetSocketAddress)여야 한다");
            }
            final InetSocketAddress target = (InetSocketAddress) address;
            final EventLoop loop = common.nextEventLoop();
            final Promise<NettyStrandConnection> promise = new DefaultPromise<>(loop);
            promise.setUncancellable();
            final Promise<@Nullable Void> released = new DefaultPromise<>(loop);
            released.setUncancellable();
            final ConnectAttemptState state = new ConnectAttemptState();
            final NettyConnectAttempt attempt = new NettyConnectAttempt(promise, released, state);
            if (lifecycle.accepting()) {
                accept(target, transport, loop, promise, released, state);
            } else {
                failShutdown(promise, released, target);
            }
            return attempt;
        }

        private void accept(
                final InetSocketAddress target,
                final Transport transport,
                final EventLoop loop,
                final Promise<NettyStrandConnection> promise,
                final Promise<@Nullable Void> released,
                final ConnectAttemptState state) {
            final long now = common.nanoTime();
            final ConnectionBudgets budgets = common.newConnectionBudgets();
            final Resource denied = ConnectionEngine.admit(budgets, common.space);
            if (denied == null) {
                reserve(target, transport, loop, promise, released, state, now, budgets);
            } else {
                promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                        target, PreparationStage.CONNECTION, new ResourceExhaustedException(denied))));
                released.trySuccess(null);
            }
        }

        private void reserve(
                final InetSocketAddress target,
                final Transport transport,
                final EventLoop loop,
                final Promise<NettyStrandConnection> promise,
                final Promise<@Nullable Void> released,
                final ConnectAttemptState state,
                final long now,
                final ConnectionBudgets budgets) {
            final PreparationBytes preparationBytes = new PreparationBytes(budgets);
            if (preparationBytes.tryReserve(retainedInputBytes(target))) {
                startRegistered(target, transport, loop, promise, released, state, now, budgets, preparationBytes);
            } else {
                ConnectionEngine.cancelAdmission(budgets, common.space);
                promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                        target,
                        PreparationStage.CONNECTION,
                        new ResourceExhaustedException(Resource.PREPARATION_BYTES))));
                released.trySuccess(null);
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason =
                        "Any failure while starting the client socket must release the admission and fail the attempt promise.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void startRegistered(
                final InetSocketAddress target,
                final Transport transport,
                final EventLoop loop,
                final Promise<NettyStrandConnection> promise,
                final Promise<@Nullable Void> released,
                final ConnectAttemptState state,
                final long now,
                final ConnectionBudgets budgets,
                final PreparationBytes preparationBytes) {
            final ConnectionParams params = new ConnectionParams(
                    ConnectionAssemblies.join(
                            ConnectionAssemblies.core(
                                    ConnectionParams.Role.CLIENT,
                                    configSource.create(),
                                    target,
                                    loop,
                                    new SerialExecutor(common.executor),
                                    common.executor,
                                    budgets,
                                    common.space,
                                    common.nanoClock),
                            ConnectionAssemblies.tail(
                                    preparationObserver(promise),
                                    handler,
                                    null,
                                    null,
                                    common.tls(target.getHostString(), target.getPort()),
                                    common.allocator)),
                    common.maxFrameSize,
                    common.deadlineAt(now),
                    common.closeFinishNanos,
                    common.writeQueueBytes);
            params.configureClientAttempt(state, released, preparationBytes, resolver, transport);
            final StrandChannel channel = new StrandChannel();
            final NettyStrandConnection connection = new NettyStrandConnection(params, channel);
            params.onTerminated(() -> lifecycle.unregister(connection));
            if (lifecycle.register(connection)) {
                try {
                    channel.config().setTcpNoDelay(true);
                    connection.startClient(target);
                } catch (RuntimeException | Error e) {
                    lifecycle.unregister(connection);
                    preparationBytes.releaseAll();
                    ConnectionEngine.cancelAdmission(budgets, common.space);
                    promise.tryFailure(e);
                    released.trySuccess(null);
                }
            } else {
                preparationBytes.releaseAll();
                ConnectionEngine.cancelAdmission(budgets, common.space);
                failShutdown(promise, released, target);
            }
        }

        private void failShutdown(
                final Promise<NettyStrandConnection> promise,
                final Promise<@Nullable Void> released,
                final InetSocketAddress target) {
            promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                    target, PreparationStage.CONNECTION, new IllegalStateException("전체 종료를 시작해 새 연결 시도를 받지 않는다"))));
            released.trySuccess(null);
        }

        private ConnectionParams.PreparationObserver preparationObserver(final Promise<NettyStrandConnection> promise) {
            return new ConnectionParams.PreparationObserver() {
                @Override
                public void ready(final NettyStrandConnection connection) {
                    promise.trySuccess(connection);
                }

                @Override
                public void failed(final PreparationFailure failure) {
                    promise.tryFailure(new PreparationFailedException(failure));
                }
            };
        }

        private long retainedInputBytes(final InetSocketAddress target) {
            final long bytes = target.getHostString().getBytes(StandardCharsets.UTF_8).length;
            return bytes + credentialBytes;
        }
    }

    /// Returns the current and peak usage of an owner-scoped resource.
    public ResourceUsage resourceUsage(final Resource resource) {
        return common.resourceUsage(resource);
    }

    /// Stops this client and closes its connections.
    public Future<@Nullable Void> shutdown() {
        return lifecycle.shutdown();
    }

    /// Returns the final outcome of this client's shutdown.
    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    /// Returns a future that completes after all client resources are released.
    public Future<@Nullable Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
