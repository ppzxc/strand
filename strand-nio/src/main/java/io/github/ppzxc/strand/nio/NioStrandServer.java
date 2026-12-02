package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Accepts incoming NIO-backed Strand connections. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class NioStrandServer {
    private final CommonSettings.Common common;
    private final CredentialVerifier verifier;
    private final @Nullable RequestHandler handlerValue;
    private final @Nullable ConnectionHandlerFactory factory;
    private final @Nullable Consumer<PreparationFailure> failureListener;
    private final UnreleasedHandlers unreleased = new UnreleasedHandlers();
    private final OwnerShutdown lifecycle;

    private NioStrandServer(
            final CommonSettings.Common common,
            final CredentialVerifier verifier,
            final @Nullable RequestHandler handlerValue,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable Consumer<PreparationFailure> failureListener) {
        this.common = common;
        this.verifier = verifier;
        this.handlerValue = handlerValue;
        this.factory = factory;
        this.failureListener = failureListener;
        this.lifecycle = common.newOwnerShutdown(unreleased);
    }

    /** Creates a builder for an NIO server. */
    public static Builder builder() {
        return new Builder();
    }

    /** Builds an NIO server and its connection settings. */
    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable CredentialVerifier verifier;
        private @Nullable RequestHandler handlerValue;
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

        public NioStrandServer build() {
            if (handlerValue != null && factory != null) {
                throw new IllegalArgumentException("handler와 handlerFactory는 함께 쓸 수 없다");
            }
            final Common common = validate();
            return new NioStrandServer(
                    common, Objects.requireNonNull(verifier), handlerValue, factory, failureListener);
        }
    }

    /** Binds a listener to the address and completes with the active listener. */
    @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "After listener registration the Listener owns the channel; setup failures close it before ownership transfers.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Listen setup reports RuntimeException as a failed stage and leaves Error to skip the quiet close.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
                    server.bind(address);
                    final Listener listener = new Listener(
                            server,
                            server.getLocalAddress(),
                            channel -> new Admission().admit(channel),
                            common.executor,
                            common.shutdownDeadlineNanos());
                    if (lifecycle.register(listener)) {
                        future.complete(listener);
                    } else {
                        listener.close();
                        future.completeExceptionally(new IllegalStateException("전체 종료를 시작해 새 리스닝을 받지 않는다"));
                    }
                } catch (IOException | RuntimeException e) {
                    closeQuietly(server);
                    throw e;
                }
            } catch (IOException | RuntimeException e) {
                future.completeExceptionally(e);
            }
        }
        return future.thenApply(listener -> listener);
    }

    @PolicyException(
            rule = "EmptyCatch",
            reason = "Server cleanup must preserve the original setup failure when close also fails.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @SuppressWarnings("EmptyCatch")
    private static void closeQuietly(final ServerSocketChannel server) {
        try {
            server.close();
        } catch (IOException ignored) {

        }
    }

    private final class Admission {
        private final boolean ready;

        private Admission() {
            ready = true;
        }

        private void admit(final SocketChannel channel) {
            final long now = common.nanoTime();
            final Optional<SocketAddress> remoteValue = remoteOf(channel);
            if (ready && remoteValue.isPresent()) {
                acceptRemote(channel, remoteValue.get(), now);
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

        private void acceptRemote(final SocketChannel channel, final SocketAddress remote, final long now) {
            final ConnectionBudgets budgets = common.newConnectionBudgets();
            final Resource denied = ConnectionAdmission.admit(budgets, common.space);
            if (denied == null) {
                startAdmitted(channel, remote, now, budgets);
            } else {
                PassageFactory.closeQuietly(channel);
                report(new PreparationFailure(
                        remote, PreparationStage.CONNECTION, new ResourceExhaustedException(denied)));
            }
        }

        @SuppressWarnings("PMD.AvoidCatchingGenericException")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "A connection-start failure releases the admission and still propagates to the accept loop.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void startAdmitted(
                final SocketChannel channel,
                final SocketAddress remote,
                final long now,
                final ConnectionBudgets budgets) {
            final ConnectionParams params = new ConnectionParams(
                    ConnectionParams.Role.SERVER,
                    common.endpointConfig(),
                    remaining -> PassageFactory.open(channel, common.tlsContext(), null, 0),
                    remote,
                    new ConnectionRuntime(new SerialExecutor(common.executor), common.executor, budgets, common.space),
                    new ConnectionTiming(
                            common.maxFrameSize,
                            common.deadlineAt(now),
                            common.closeFinishNanos,
                            common.writeQueueBytes,
                            common.nanoClock),
                    observer(),
                    new ConnectionHandlers(handlerValue, factory, verifier));
            common.configureServer(params, unreleased);
            final NioStrandConnection connection = new NioStrandConnection(params);
            if (lifecycle.register(connection)) {
                params.onTerminated(() -> lifecycle.unregister(connection));
                try {
                    connection.start();
                } catch (RuntimeException | Error e) {
                    lifecycle.unregister(connection);
                    ConnectionAdmission.cancelAdmission(budgets, common.space);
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
                @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
                @PolicyException(
                        rule = "PMD.UncommentedEmptyMethodBody",
                        reason =
                                "Server connection readiness is tracked by lifecycle registration, not an observer callback.",
                        approvedBy = "ppzxc (#512)",
                        reviewBy = "2027-02-23")
                public void ready(NioStrandConnection connection) {}

                @Override
                public void failed(final PreparationFailure failure) {
                    deliver(failure);
                }

                @Override
                @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
                @PolicyException(
                        rule = "PMD.UncommentedEmptyMethodBody",
                        reason = "Server rejection handling is owned by connection and listener lifecycle cleanup.",
                        approvedBy = "ppzxc (#512)",
                        reviewBy = "2027-02-23")
                public void rejected(PreparationFailure failure) {}
            };
        }

        @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
        @PolicyException(
                rule = "EmptyCatch",
                reason = "Failure notification is best effort when the configured executor rejects delivery.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "Executor rejection while reporting a preparation failure must not replace that failure.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void report(final PreparationFailure failure) {
            try {
                common.execute(() -> deliver(failure));
            } catch (RuntimeException ignored) {

            }
        }

        @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
        @PolicyException(
                rule = "EmptyCatch",
                reason = "A failure-listener exception must not escape the transport's failure-reporting path.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "PMD.AvoidCatchingGenericException",
                reason = "A failure listener must not replace the preparation failure it is reporting.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void deliver(final PreparationFailure failure) {
            final Consumer<PreparationFailure> listener = failureListener;
            if (listener != null) {
                try {
                    listener.accept(failure);
                } catch (RuntimeException ignored) {

                }
            }
        }
    }

    /** Returns handlers the application has not yet claimed after preparation
     * timed out. */
    public List<UnreleasedHandler> unreleasedHandlers() {
        return unreleased.snapshot();
    }

    /** Returns the current and peak usage of an owner-scoped resource. */
    public ResourceUsage resourceUsage(final Resource resource) {
        return common.resourceUsage(resource);
    }

    /** Stops accepting connections and closes this server's resources. */
    public CompletionStage<@Nullable Void> shutdown() {
        return lifecycle.shutdown();
    }

    /** Returns the final outcome of this server's shutdown. */
    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    /** Returns a stage that completes after all server resources are released. */
    public CompletionStage<@Nullable Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
