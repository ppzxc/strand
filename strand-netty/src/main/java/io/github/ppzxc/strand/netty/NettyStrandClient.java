package io.github.ppzxc.strand.netty;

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
        this.lifecycle = new OwnerShutdown(common, null);
    }

    private interface EndpointConfigSource {
        EndpointConfig create();
    }

    public static Builder builder() {
        return new Builder();
    }

    /// Builds a configured NettyStrandClient.
    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable Credentials credentials;
        private @Nullable RequestHandler handler;
        private HostResolver resolver = HostResolver.SYSTEM;

        private Builder() {}

        Builder resolver(final HostResolver value) {
            this.resolver = Objects.requireNonNull(value, "resolver");
            return this;
        }

        @Override
        Builder self() {
            return this;
        }

        @Override
        void collectMissing(List<String> missing) {}

        public Builder credentials(final Credentials value) {
            this.credentials = Objects.requireNonNull(value, "credentials");
            return this;
        }

        public Builder handler(final RequestHandler value) {
            this.handler = Objects.requireNonNull(value, "handler");
            return this;
        }

        public NettyStrandClient build() {
            final Common common = validate();
            final Credentials auth = credentials;
            return new NettyStrandClient(
                    common,
                    () -> {
                        final EndpointConfig config = common.endpointConfig();
                        return auth == null ? config : config.auth(auth.mechanism(), auth.secret());
                    },
                    handler,
                    resolver,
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
        Objects.requireNonNull(transport, "transport");
        if (transport.isWebSocket()) {
            WireFactory.requireCodec();
        }
        Objects.requireNonNull(address, "address");
        if (!(address instanceof InetSocketAddress)) {
            throw new IllegalArgumentException("TCP 주소(InetSocketAddress)여야 한다");
        }
        final InetSocketAddress target = (InetSocketAddress) address;
        final EventLoop loop = common.group.next();
        final Promise<NettyStrandConnection> promise = loop.newPromise();
        promise.setUncancellable();
        final Promise<@Nullable Void> released = loop.newPromise();
        released.setUncancellable();
        final ConnectAttemptState state = new ConnectAttemptState();
        final NettyConnectAttempt attempt = new NettyConnectAttempt(promise, released, state);
        if (!lifecycle.accepting()) {
            failShutdown(promise, released, target);
            return attempt;
        }
        final long now = common.nanoClock.getAsLong();
        final ConnectionBudgets budgets = common.owner.newConnection(common.limits);
        final Resource denied = ConnectionEngine.admit(budgets, common.space);
        if (denied != null) {
            promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                    target, PreparationStage.CONNECTION, new ResourceExhaustedException(denied))));
            released.trySuccess(null);
            return attempt;
        }
        final PreparationBytes preparationBytes = new PreparationBytes(budgets);
        if (!preparationBytes.tryReserve(retainedInputBytes(target))) {
            ConnectionEngine.cancelAdmission(budgets, common.space);
            promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                    target, PreparationStage.CONNECTION, new ResourceExhaustedException(Resource.PREPARATION_BYTES))));
            released.trySuccess(null);
            return attempt;
        }
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                configSource.create(),
                target,
                loop,
                new SerialExecutor(common.executor),
                common.executor,
                budgets,
                common.space,
                common.maxFrameSize,
                common.deadlineAt(now),
                common.closeFinishNanos,
                common.writeQueueBytes,
                common.nanoClock,
                preparationObserver(promise),
                handler,
                null,
                null,
                common.tls(target.getHostString(), target.getPort()),
                common.allocator);
        params.attempt = state;
        params.released = released;
        params.preparationBytes = preparationBytes;
        params.resolver = resolver;
        params.transport = transport;
        final StrandChannel channel = new StrandChannel();
        final NettyStrandConnection connection = new NettyStrandConnection(params, channel);
        params.terminated = () -> lifecycle.unregister(connection);
        if (!lifecycle.register(connection)) {
            preparationBytes.releaseAll();
            ConnectionEngine.cancelAdmission(budgets, common.space);
            failShutdown(promise, released, target);
            return attempt;
        }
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
        return attempt;
    }

    private static void failShutdown(
            final Promise<NettyStrandConnection> promise,
            final Promise<@Nullable Void> released,
            final InetSocketAddress target) {
        promise.tryFailure(new PreparationFailedException(new PreparationFailure(
                target, PreparationStage.CONNECTION, new IllegalStateException("전체 종료를 시작해 새 연결 시도를 받지 않는다"))));
        released.trySuccess(null);
    }

    private static ConnectionParams.PreparationObserver preparationObserver(
            final Promise<NettyStrandConnection> promise) {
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

    /// Returns the current and peak usage of an owner-scoped resource.
    public ResourceUsage resourceUsage(final Resource resource) {
        return common.owner.usage(resource);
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
