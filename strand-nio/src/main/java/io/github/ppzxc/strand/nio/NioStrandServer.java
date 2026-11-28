package io.github.ppzxc.strand.nio;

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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("EmptyCatch")
public final class NioStrandServer {
    private final CommonSettings.Common common;
    private final CredentialVerifier verifier;
    private final @Nullable RequestHandler handler;
    private final @Nullable ConnectionHandlerFactory factory;
    private final @Nullable Consumer<PreparationFailure> failureListener;
    private final UnreleasedHandlers unreleased = new UnreleasedHandlers();
    private final OwnerShutdown lifecycle;

    private NioStrandServer(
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
        this.lifecycle = new OwnerShutdown(common, unreleased);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder extends CommonSettings<Builder> {
        private @Nullable CredentialVerifier verifier;
        private @Nullable RequestHandler handler;
        private @Nullable ConnectionHandlerFactory factory;
        private @Nullable Consumer<PreparationFailure> failureListener;

        private Builder() {}

        @Override
        Builder self() {
            return this;
        }

        @Override
        void collectMissing(final List<String> missing) {
            if (verifier == null) {
                missing.add("authenticate");
            }
            if (handler == null && factory == null) {
                missing.add("handler 또는 handlerFactory");
            }
        }

        public Builder authenticate(final CredentialVerifier value) {
            this.verifier = Objects.requireNonNull(value, "authenticate");
            return this;
        }

        public Builder handler(final RequestHandler value) {
            this.handler = Objects.requireNonNull(value, "handler");
            return this;
        }

        public Builder handlerFactory(final ConnectionHandlerFactory value) {
            this.factory = Objects.requireNonNull(value, "handlerFactory");
            return this;
        }

        public Builder onConnectionFailure(final Consumer<PreparationFailure> value) {
            this.failureListener = Objects.requireNonNull(value, "onConnectionFailure");
            return this;
        }

        public NioStrandServer build() {
            if (handler != null && factory != null) {
                throw new IllegalArgumentException("handler와 handlerFactory는 함께 쓸 수 없다");
            }
            final Common common = validate();
            return new NioStrandServer(common, Objects.requireNonNull(verifier), handler, factory, failureListener);
        }
    }

    public CompletionStage<Listener> listen(final SocketAddress address) {
        Objects.requireNonNull(address, "address");
        final CompletableFuture<Listener> future = new CompletableFuture<>();
        if (!lifecycle.accepting()) {
            future.completeExceptionally(new IllegalStateException("전체 종료를 시작해 새 리스닝을 받지 않는다"));
            return future.thenApply(listener -> listener);
        }
        try {
            final ServerSocketChannel server = ServerSocketChannel.open();
            try {
                server.setOption(StandardSocketOptions.SO_REUSEADDR, true);
                server.bind(address);
                final Listener listener = new Listener(
                        server,
                        server.getLocalAddress(),
                        this::admit,
                        common.executor,
                        common.shutdownDeadline.toNanos());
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
        return future.thenApply(listener -> listener);
    }

    private static void closeQuietly(final ServerSocketChannel server) {
        try {
            server.close();
        } catch (IOException ignored) {

        }
    }

    private void admit(final SocketChannel channel) {
        final long now = common.nanoClock.getAsLong();
        final SocketAddress remote;
        try {

            remote = Objects.requireNonNull(channel.getRemoteAddress());
            channel.setOption(StandardSocketOptions.TCP_NODELAY, true);
        } catch (IOException e) {
            PassageFactory.closeQuietly(channel);
            return;
        }
        final ConnectionBudgets budgets = common.owner.newConnection(common.limits);
        final Resource denied = ConnectionEngine.admit(budgets, common.space);
        if (denied != null) {
            PassageFactory.closeQuietly(channel);
            report(new PreparationFailure(remote, PreparationStage.CONNECTION, new ResourceExhaustedException(denied)));
            return;
        }
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.SERVER,
                common.endpointConfig(),
                remaining -> PassageFactory.open(channel, common.security.tlsContext(), null, 0),
                remote,
                new SerialExecutor(common.executor),
                common.executor,
                budgets,
                common.space,
                common.maxFrameSize,
                common.deadlineAt(now),
                common.closeFinishNanos,
                common.writeQueueBytes,
                common.nanoClock,
                new ConnectionParams.PreparationObserver() {
                    @Override
                    public void ready(NioStrandConnection connection) {}

                    @Override
                    public void failed(final PreparationFailure failure) {
                        deliver(failure);
                    }

                    @Override
                    public void rejected(PreparationFailure failure) {}
                },
                handler,
                factory,
                verifier);
        params.unreleased = unreleased;
        params.passageWrapper = common.passageWrapper;
        final NioStrandConnection connection = new NioStrandConnection(params);
        if (!lifecycle.register(connection)) {

            ConnectionEngine.cancelAdmission(budgets, common.space);
            PassageFactory.closeQuietly(channel);
            return;
        }
        params.terminated = () -> lifecycle.unregister(connection);
        try {
            connection.start();
        } catch (RuntimeException | Error e) {
            lifecycle.unregister(connection);
            ConnectionEngine.cancelAdmission(budgets, common.space);
            throw e;
        }
    }

    private void report(final PreparationFailure failure) {
        try {
            common.executor.execute(() -> deliver(failure));
        } catch (RuntimeException ignored) {

        }
    }

    private void deliver(final PreparationFailure failure) {
        final Consumer<PreparationFailure> listener = failureListener;
        if (listener == null) {
            return;
        }
        try {
            listener.accept(failure);
        } catch (RuntimeException ignored) {

        }
    }

    /** Returns handlers the application has not yet claimed after preparation timed out. */
    public List<UnreleasedHandler> unreleasedHandlers() {
        return unreleased.snapshot();
    }

    /** Returns the current and peak usage of an owner-scoped resource. */
    public ResourceUsage resourceUsage(final Resource resource) {
        return common.owner.usage(resource);
    }

    /** Stops accepting connections and closes this server's resources. */
    public CompletionStage<Void> shutdown() {
        return lifecycle.shutdown();
    }

    /** Returns the final outcome of this server's shutdown. */
    public Result<ShutdownResult> shutdownResult() {
        return lifecycle.result();
    }

    /** Returns a stage that completes after all server resources are released. */
    public CompletionStage<Void> resourcesTerminated() {
        return lifecycle.terminated();
    }
}
