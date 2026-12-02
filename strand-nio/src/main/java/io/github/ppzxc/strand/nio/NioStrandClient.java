package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Creates NIO-backed connections to a Strand server. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class NioStrandClient {
    private final CommonSettings.Common common;
    private final EndpointConfigSource configSource;
    private final @Nullable RequestHandler handlerValue;
    private final TcpConnector.Resolver resolverValue;
    private final long credentialBytes;
    private final OwnerShutdown lifecycle;

    private NioStrandClient(
            final CommonSettings.Common common,
            final EndpointConfigSource configSource,
            final @Nullable RequestHandler handlerValue,
            final TcpConnector.Resolver resolverValue,
            final long credentialBytes) {
        this.resolverValue = resolverValue;
        this.credentialBytes = credentialBytes;
        this.common = common;
        this.configSource = configSource;
        this.handlerValue = handlerValue;
        this.lifecycle = common.newOwnerShutdown(null);
    }

    @FunctionalInterface
    private interface EndpointConfigSource {
        EndpointConfig create();
    }

    /** Creates a builder for an NIO client. */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an NIO client and its connection settings. */
    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable Credentials credentialsValue;
        private @Nullable RequestHandler handlerValue;
        private TcpConnector.Resolver resolverValue = InetAddress::getAllByName;

        private Builder() {
            super();
        }

        @CanIgnoreReturnValue
        Builder resolver(final TcpConnector.Resolver value) {
            this.resolverValue = Objects.requireNonNull(value, "resolver");
            return this;
        }

        @Override
        Builder self() {
            return this;
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Client builder has no extra required configuration to collect.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void collectMissing(List<String> missing) {}

        @CanIgnoreReturnValue
        public Builder credentials(final Credentials value) {
            this.credentialsValue = Objects.requireNonNull(value, "credentials");
            return this;
        }

        @CanIgnoreReturnValue
        public Builder handler(final RequestHandler value) {
            this.handlerValue = Objects.requireNonNull(value, "handler");
            return this;
        }

        /** Builds the client using the configured authentication and request handler. */
        public NioStrandClient build() {
            final Common common = validate();
            final Credentials auth = credentialsValue;
            return new NioStrandClient(
                    common,
                    () -> {
                        final EndpointConfig config = common.endpointConfig();
                        return auth == null ? config : config.auth(auth.mechanism(), auth.secret());
                    },
                    handlerValue,
                    resolverValue,
                    auth == null ? 0 : auth.mechanism().length() + auth.secret().length);
        }
    }

    /** Connects to a server and completes when connection preparation succeeds
     * or fails. */
    public CompletionStage<NioStrandConnection> connect(final SocketAddress address) {
        return connectAttempt(address).result();
    }

    /** Starts a connection attempt and exposes its result and transport-release stages. */
    public NioConnectAttempt connectAttempt(final SocketAddress address) {
        return new ConnectAttempt().open(address);
    }

    private final class ConnectAttempt {
        private final boolean live;

        private ConnectAttempt() {
            live = true;
        }

        private NioConnectAttempt open(final SocketAddress address) {
            if (!live || !(Objects.requireNonNull(address, "address") instanceof InetSocketAddress)) {
                throw new IllegalArgumentException("TCP 주소(InetSocketAddress)여야 한다");
            }
            final InetSocketAddress target = (InetSocketAddress) address;
            final CompletableFuture<NioStrandConnection> future = new CompletableFuture<>();
            final CompletableFuture<@Nullable Void> released = new CompletableFuture<>();
            final ConnectAttemptState state = new ConnectAttemptState();
            final NioConnectAttempt attempt = new NioConnectAttempt(
                    future.thenApply(connection -> connection), released.thenApply(done -> null), state);
            if (lifecycle.accepting()) {
                begin(target, future, released, state);
            } else {
                failWith(future, released, target, new IllegalStateException("전체 종료를 시작해 새 연결 시도를 받지 않는다"));
            }
            return attempt;
        }

        private void begin(
                final InetSocketAddress target,
                final CompletableFuture<NioStrandConnection> future,
                final CompletableFuture<@Nullable Void> released,
                final ConnectAttemptState state) {
            final long now = common.nanoTime();
            final ConnectionBudgets budgets = common.newConnectionBudgets();
            final Resource denied = ConnectionAdmission.admit(budgets, common.space);
            if (denied == null) {
                reserve(target, future, released, state, budgets, now);
            } else {
                fail(future, released, target, denied);
            }
        }

        private void reserve(
                final InetSocketAddress target,
                final CompletableFuture<NioStrandConnection> future,
                final CompletableFuture<@Nullable Void> released,
                final ConnectAttemptState state,
                final ConnectionBudgets budgets,
                final long now) {
            final PreparationBytes preparationBytes = new PreparationBytes(budgets);
            if (preparationBytes.tryReserve(retainedInputBytes(target))) {
                openReserved(target, future, released, state, budgets, preparationBytes, now);
            } else {
                ConnectionAdmission.cancelAdmission(budgets, common.space);
                fail(future, released, target, Resource.PREPARATION_BYTES);
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "A connection-start failure unregisters the attempt and still releases its admission.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void openReserved(
                final InetSocketAddress target,
                final CompletableFuture<NioStrandConnection> future,
                final CompletableFuture<@Nullable Void> released,
                final ConnectAttemptState state,
                final ConnectionBudgets budgets,
                final PreparationBytes preparationBytes,
                final long now) {
            final ConnectionParams params = new ConnectionParams(
                    ConnectionParams.Role.CLIENT,
                    configSource.create(),
                    new TcpConnector(
                            budgets,
                            target,
                            common.tlsContext(),
                            resolverValue,
                            common.executor,
                            state,
                            preparationBytes,
                            common.nanoClock),
                    target,
                    new ConnectionRuntime(new SerialExecutor(common.executor), common.executor, budgets, common.space),
                    new ConnectionTiming(
                            common.maxFrameSize,
                            common.deadlineAt(now),
                            common.closeFinishNanos,
                            common.writeQueueBytes,
                            common.nanoClock),
                    preparationObserver(future),
                    new ConnectionHandlers(handlerValue, null, null));
            common.configureClient(params, state, preparationBytes, released);
            final NioStrandConnection connection = new NioStrandConnection(params);
            if (lifecycle.register(connection)) {
                params.onTerminated(() -> lifecycle.unregister(connection));
                try {
                    connection.start();
                } catch (RuntimeException | Error e) {
                    lifecycle.unregister(connection);
                    preparationBytes.releaseAll();
                    ConnectionAdmission.cancelAdmission(budgets, common.space);
                    future.completeExceptionally(e);
                    released.complete(null);
                }
            } else {
                preparationBytes.releaseAll();
                ConnectionAdmission.cancelAdmission(budgets, common.space);
                failWith(future, released, target, new IllegalStateException("전체 종료를 시작해 새 연결 시도를 받지 않는다"));
            }
        }

        private void fail(
                final CompletableFuture<NioStrandConnection> future,
                final CompletableFuture<@Nullable Void> released,
                final InetSocketAddress target,
                final Resource denied) {
            failWith(future, released, target, new ResourceExhaustedException(denied));
        }

        private void failWith(
                final CompletableFuture<NioStrandConnection> future,
                final CompletableFuture<@Nullable Void> released,
                final InetSocketAddress target,
                final RuntimeException cause) {
            future.completeExceptionally(
                    new PreparationFailedException(new PreparationFailure(target, PreparationStage.CONNECTION, cause)));
            released.complete(null);
        }

        private ConnectionParams.PreparationObserver preparationObserver(
                final CompletableFuture<NioStrandConnection> future) {
            return new ConnectionParams.PreparationObserver() {
                @Override
                public void ready(final NioStrandConnection connection) {
                    future.complete(connection);
                }

                @Override
                public void failed(final PreparationFailure failure) {
                    future.completeExceptionally(new PreparationFailedException(failure));
                }
            };
        }

        private long retainedInputBytes(final InetSocketAddress target) {
            final long bytes = target.getHostString().getBytes(StandardCharsets.UTF_8).length;
            return bytes + credentialBytes;
        }
    }

    /** Returns current and peak usage for an owner-scoped resource. */
    public ResourceUsage resourceUsage(final Resource resource) {
        return common.resourceUsage(resource);
    }

    /** Stops new connection attempts and begins client shutdown. */
    public CompletionStage<@Nullable Void> shutdown() {
        return lifecycle.shutdown();
    }

    /** Returns the final outcome of client shutdown. */
    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    /** Returns a stage that completes after all client resources are released. */
    public CompletionStage<@Nullable Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
