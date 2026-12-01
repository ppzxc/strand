package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.io.IOException;
import java.net.SocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection startup params carry NIO-only internal transport and budget types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ConnectionParams {
    private final Role connectionRole;
    final EndpointConfig config;
    final PassageOpener opener;
    final SocketAddress remoteAddress;
    final SerialExecutor executor;

    final Executor appExecutor;

    private final ConnectionBudgets connectionBudgets;
    final ProgressSpace space;
    final long maxFrameSize;

    final long prepDeadlineAt;

    final long closeFinishNanos;
    final long writeQueueBytes;
    final LongSupplier nanoClock;
    final PreparationObserver observer;
    final @Nullable RequestHandler handler;
    final @Nullable ConnectionHandlerFactory factory;
    final @Nullable CredentialVerifier verifier;

    @Nullable
    ConnectAttemptState attempt;

    @Nullable
    UnreleasedHandlers unreleased;

    @Nullable
    PreparationBytes preparationBytes;

    PassageWrapping.@Nullable Wrapper passageWrapper;

    Runnable terminated = () -> {};

    @Nullable
    CompletableFuture<@Nullable Void> released;

    long fallbackNanos = Long.MAX_VALUE;

    enum Role {
        CLIENT,
        SERVER
    }

    @FunctionalInterface
    interface PassageOpener {

        Passage open(long remainingNanos) throws IOException;
    }

    interface PreparationObserver {
        void ready(NioStrandConnection connection);

        void failed(PreparationFailure failure);

        default void rejected(final PreparationFailure failure) {
            failed(failure);
        }
    }

    ConnectionParams(
            final Role role,
            final EndpointConfig config,
            final PassageOpener opener,
            final SocketAddress remoteAddress,
            final SerialExecutor executor,
            final Executor appExecutor,
            final ConnectionBudgets budgets,
            final ProgressSpace space,
            final long maxFrameSize,
            final long prepDeadlineAt,
            final long closeFinishNanos,
            final long writeQueueBytes,
            final LongSupplier nanoClock,
            final PreparationObserver observer,
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier) {
        this.connectionRole = role;
        this.config = config;
        this.opener = opener;
        this.remoteAddress = remoteAddress;
        this.executor = executor;
        this.appExecutor = appExecutor;
        this.connectionBudgets = budgets;
        this.space = space;
        this.maxFrameSize = maxFrameSize;
        this.prepDeadlineAt = prepDeadlineAt;
        this.closeFinishNanos = closeFinishNanos;
        this.writeQueueBytes = writeQueueBytes;
        this.nanoClock = nanoClock;
        this.observer = observer;
        this.handler = handler;
        this.factory = factory;
        this.verifier = verifier;
    }

    Role role() {
        return connectionRole;
    }

    ConnectionBudgets budgets() {
        return connectionBudgets;
    }

    long nanoTime() {
        return nanoClock.getAsLong();
    }

    void notifyReady(final NioStrandConnection connection) {
        observer.ready(connection);
    }

    void notifyFailed(final PreparationFailure failure) {
        observer.failed(failure);
    }

    void notifyRejected(final PreparationFailure failure) {
        observer.rejected(failure);
    }

    SocketAddress peerAddress() {
        return remoteAddress;
    }

    void configureClientAttempt(
            final ConnectAttemptState state,
            final PassageWrapping.@Nullable Wrapper wrapper,
            final PreparationBytes bytes,
            final CompletableFuture<@Nullable Void> completion,
            final long fallbackByNanos) {
        this.attempt = state;
        this.passageWrapper = wrapper;
        this.preparationBytes = bytes;
        this.released = completion;
        this.fallbackNanos = fallbackByNanos;
    }

    void configureServer(final @Nullable UnreleasedHandlers handlers, final PassageWrapping.@Nullable Wrapper wrapper) {
        this.unreleased = handlers;
        this.passageWrapper = wrapper;
    }

    void onTerminated(final Runnable callback) {
        this.terminated = callback;
    }

    Passage openPassage(final long remainingNanos) throws IOException {
        return opener.open(remainingNanos);
    }

    Passage wrapPassage(final Passage passage) {
        return PassageWrapping.wrap(
                passageWrapper,
                role() == Role.CLIENT ? PassageWrapping.Side.CLIENT : PassageWrapping.Side.SERVER,
                passage);
    }

    void bindAttempt(final ConnectionEngine engine) {
        if (attempt != null) {
            attempt.bind(engine);
        }
    }

    void cancelAttempt() {
        if (attempt != null) {
            attempt.cancel();
        }
    }

    void confirmAttempt() {
        if (attempt != null) {
            attempt.confirm();
        }
    }

    boolean attemptWasCancelled() {
        return attempt != null && attempt.cancelRequested();
    }

    void releasePreparationBytes() {
        if (preparationBytes != null) {
            preparationBytes.releaseAll();
        }
    }

    void executeApplication(final Runnable task) {
        appExecutor.execute(task);
    }

    void executeConnection(final Runnable task) {
        executor.execute(task);
    }

    boolean completeReleased() {
        final CompletableFuture<@Nullable Void> completion = released;
        final boolean hasCompletion = completion != null;
        if (completion != null) {
            StageCompletion.complete(appExecutor, () -> completion.complete(null), fallbackNanos);
        }
        return hasCompletion;
    }

    void terminate() {
        terminated.run();
    }
}
