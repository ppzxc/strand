package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.io.IOException;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NioStrandServer {
    private final CommonSettings.Common common;
    private final ConnectionHandlers handlers;
    private final @Nullable Consumer<PreparationFailure> failureListener;
    private final @Nullable Consumer<Throwable> acceptFailure;
    private final UnreleasedHandlers unreleased = new UnreleasedHandlers();
    private final OwnerShutdown lifecycle;

    private NioStrandServer(
            final CommonSettings.Common common,
            final ConnectionHandlers handlers,
            final @Nullable Consumer<PreparationFailure> failureListener,
            final @Nullable Consumer<Throwable> acceptFailure) {
        this.common = common;
        this.handlers = handlers;
        this.failureListener = failureListener;
        this.acceptFailure = acceptFailure;
        this.lifecycle = common.newOwnerShutdown(unreleased);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable CredentialVerifier verifier;
        private @Nullable RequestHandler handlerValue;
        private @Nullable ConnectionHandlerFactory factory;
        private @Nullable Consumer<PreparationFailure> failureListener;
        private @Nullable Consumer<Throwable> acceptFailure;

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
            if (handlerValue == null && factory == null) {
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
            this.handlerValue = Objects.requireNonNull(value, "handler");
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

        @CanIgnoreReturnValue
        public Builder onAcceptFailure(final Consumer<Throwable> value) {
            this.acceptFailure = Objects.requireNonNull(value, "onAcceptFailure");
            return this;
        }

        public NioStrandServer build() {
            if (handlerValue != null && factory != null) {
                throw new IllegalArgumentException("handler와 handlerFactory는 함께 쓸 수 없다");
            }
            final Common common = validate();
            return new NioStrandServer(
                    common,
                    new ConnectionHandlers(handlerValue, factory, verifier, handlerFailure),
                    failureListener,
                    acceptFailure);
        }
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
    public CompletionStage<Listener> listen(final SocketAddress address) {
        Objects.requireNonNull(address, "address");
        final CompletableFuture<Listener> future = new CompletableFuture<>();
        final boolean accepting = lifecycle.accepting();
        if (!accepting) {
            future.completeExceptionally(new IllegalStateException("전체 종료를 시작해 새 리스닝을 받지 않는다"));
        }
        if (accepting) {
            try {
                final ServerSocketChannel server = ServerSocketChannel.open();
                try {
                    server.setOption(StandardSocketOptions.SO_REUSEADDR, true);
                    server.bind(address, Integer.MAX_VALUE);
                    final Listener listener = acceptFrom(server);
                    if (lifecycle.register(listener)) {
                        future.complete(listener);
                    } else {
                        listener.close();
                        future.completeExceptionally(new IllegalStateException("전체 종료를 시작해 새 리스닝을 받지 않는다"));
                    }
                } catch (IOException | RuntimeException | Error e) {
                    closeQuietly(server);
                    throw e;
                }
            } catch (IOException | RuntimeException | Error e) {
                future.completeExceptionally(e);
            }
        }
        return future.thenApply(listener -> listener);
    }

    Listener acceptFrom(final ServerSocketChannel server) throws IOException {
        return new Listener(
                server,
                server.getLocalAddress(),
                channel -> new Admission().admit(channel),
                new AcceptFailureNotice(common.executor, acceptFailure),
                common.executor,
                common.shutdownDeadlineNanos());
    }

    private static void closeQuietly(final ServerSocketChannel server) {
        try {
            server.close();
        } catch (IOException ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    private final class Admission {
        private final boolean ready;

        private Admission() {
            ready = true;
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void admit(final SocketChannel channel) {
            final Optional<SocketAddress> remoteValue = remoteOf(channel);
            if (ready && remoteValue.isPresent()) {
                final SocketAddress remote = remoteValue.get();
                try {
                    acceptRemote(channel, remote);
                } catch (RuntimeException | Error e) {
                    refuse(channel, remote, e);
                }
            }
        }

        private Optional<SocketAddress> remoteOf(final SocketChannel channel) {
            Optional<SocketAddress> remoteValue = Optional.empty();
            try {
                final SocketAddress remote = Objects.requireNonNull(channel.getRemoteAddress());
                channel.setOption(StandardSocketOptions.TCP_NODELAY, true);
                remoteValue = Optional.of(remote);
            } catch (IOException e) {
                PassageFactory.closeQuietly(channel);
            }
            return remoteValue;
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void acceptRemote(final SocketChannel channel, final SocketAddress remote) {
            final ConnectionBudgets budgets = common.newConnectionBudgets();
            final Resource denied = ConnectionAdmission.admit(budgets, common.space);
            if (denied == null) {
                try {
                    startAdmitted(channel, remote, budgets);
                } catch (RuntimeException | Error e) {
                    ConnectionAdmission.cancelAdmission(budgets, common.space);
                    throw e;
                }
            } else {
                refuse(channel, remote, new ResourceExhaustedException(denied));
            }
        }

        private void refuse(final SocketChannel channel, final SocketAddress remote, final Throwable cause) {
            PassageFactory.closeQuietly(channel);
            report(new PreparationFailure(remote, PreparationStage.CONNECTION, cause));
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void startAdmitted(
                final SocketChannel channel, final SocketAddress remote, final ConnectionBudgets budgets) {
            final ConnectionParams params = new ConnectionParams(
                    ConnectionParams.Role.SERVER,
                    common.endpointConfig(),
                    remaining -> PassageFactory.openServer(channel, common.security),
                    remote,
                    new ConnectionRuntime(new SerialExecutor(common.executor), common.executor, budgets, common.space),
                    new ConnectionTiming(
                            common.maxFrameSize,
                            common.deadlineAt(common.nanoTime()),
                            common.closeFinishNanos,
                            common.writeQueueBytes,
                            common.nanoClock),
                    observer(),
                    handlers);
            common.configureServer(params, unreleased);
            final NioStrandConnection connection = new NioStrandConnection(params);
            if (lifecycle.register(connection)) {
                params.onTerminated(() -> lifecycle.unregister(connection));
                try {
                    connection.start();
                } catch (RuntimeException | Error e) {
                    lifecycle.unregister(connection);
                    throw e;
                }
            } else {
                ConnectionAdmission.cancelAdmission(budgets, common.space);
                PassageFactory.closeQuietly(channel);
            }
        }

        private ConnectionParams.PreparationObserver observer() {
            return new ConnectionParams.PreparationObserver() {
                @Override
                public void ready(NioStrandConnection ignored) {}

                @Override
                public void failed(final PreparationFailure failure) {
                    deliver(failure);
                }

                @Override
                public void rejected(PreparationFailure ignored) {}
            };
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void report(final PreparationFailure failure) {
            try {
                common.execute(() -> deliver(failure));
            } catch (RuntimeException | Error ignored) {
                IgnoredFailure.acknowledge();
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        private void deliver(final PreparationFailure failure) {
            final Consumer<PreparationFailure> listener = failureListener;
            if (listener != null) {
                try {
                    listener.accept(failure);
                } catch (RuntimeException ignored) {
                    IgnoredFailure.acknowledge();
                }
            }
        }
    }

    public List<UnreleasedHandler> unreleasedHandlers() {
        return unreleased.snapshot();
    }

    public ResourceUsage resourceUsage(final Resource resource) {
        return common.resourceUsage(resource);
    }

    public CompletionStage<@Nullable Void> shutdown() {
        return lifecycle.shutdown();
    }

    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    public CompletionStage<@Nullable Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
