package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.util.concurrent.Promise;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection callbacks are queued on the netty.internal serial executor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ConnectionSignals {
    static final int ROLE = 0;
    static final int CONFIG = 1;
    static final int ADDRESS = 2;
    static final int LOOP = 3;
    static final int EXECUTOR = 4;
    static final int APP_EXECUTOR = 5;
    static final int BUDGETS = 6;
    static final int SPACE = 7;
    static final int CLOCK = 8;
    static final int OBSERVER = 9;
    static final int HANDLER = 10;
    static final int FACTORY = 11;
    static final int VERIFIER = 12;
    static final int TLS = 13;
    static final int ALLOCATOR = 14;
    static final int MAX_FRAME = 0;
    static final int PREPARE_BY = 1;
    static final int CLOSE_FINISH = 2;
    static final int WRITE_QUEUE = 3;

    final SerialExecutor executor;
    final Executor appExecutor;
    final LongSupplier nanoClock;
    private final ConnectionParams.PreparationObserver observer;
    final @Nullable RequestHandler handler;
    final @Nullable ConnectionHandlerFactory factory;
    final @Nullable CredentialVerifier verifier;
    final AtomicReference<Runnable> terminated = new AtomicReference<>(() -> {});

    @Nullable
    Promise<@Nullable Void> released;

    HostResolver resolver = HostResolver.SYSTEM;
    Transport transport = Transport.tcp();

    ConnectionSignals(final Object... supplied) {
        this(
                (SerialExecutor) Objects.requireNonNull(supplied[EXECUTOR]),
                (Executor) Objects.requireNonNull(supplied[APP_EXECUTOR]),
                (LongSupplier) Objects.requireNonNull(supplied[CLOCK]),
                (ConnectionParams.PreparationObserver) Objects.requireNonNull(supplied[OBSERVER]),
                (RequestHandler) supplied[HANDLER],
                (ConnectionHandlerFactory) supplied[FACTORY],
                (CredentialVerifier) supplied[VERIFIER]);
    }

    private ConnectionSignals(
            final SerialExecutor executor,
            final Executor appExecutor,
            final LongSupplier nanoClock,
            final ConnectionParams.PreparationObserver observer,
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier) {
        this.executor = executor;
        this.appExecutor = appExecutor;
        this.nanoClock = nanoClock;
        this.observer = observer;
        this.handler = handler;
        this.factory = factory;
        this.verifier = verifier;
    }

    final void notifyReady(final NettyStrandConnection connection) {
        observer.ready(connection);
    }

    final void notifyFailed(final PreparationFailure failure) {
        observer.failed(failure);
    }

    final void notifyRejected(final PreparationFailure failure) {
        observer.rejected(failure);
    }

    final InetAddress[] resolve(final String host) throws UnknownHostException {
        return resolver.resolve(host);
    }

    final void executeApplication(final Runnable task) {
        appExecutor.execute(task);
    }

    final void executeConnection(final Runnable task) {
        executor.execute(task);
    }

    final void onTerminated(final Runnable callback) {
        this.terminated.set(callback);
    }

    final void terminate() {
        Objects.requireNonNull(terminated.get()).run();
    }

    final boolean isWebSocketTransport() {
        return transport.isWebSocket();
    }

    final @Nullable String webSocketPath() {
        return transport.path();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Executor rejection must still complete the released promise.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final boolean completeReleased() {
        final Promise<@Nullable Void> completion = released;
        final boolean hasCompletion = completion != null;
        if (completion != null) {
            try {
                appExecutor.execute(() -> completion.trySuccess(null));
            } catch (RuntimeException | Error e) {
                completion.trySuccess(null);
            }
        }
        return hasCompletion;
    }
}
