package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.Promise;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectionParams {
    private final Role connectionRole;
    final EndpointConfig config;
    final SocketAddress remoteAddress;
    final EventLoop loop;

    final SerialExecutor executor;
    final Executor appExecutor;

    private final ConnectionBudgets connectionBudgets;
    final ProgressSpace space;
    final long maxFrameSize;
    final long prepareByNanos;

    final long closeFinishNanos;
    final long writeQueueBytes;
    final LongSupplier nanoClock;
    final PreparationObserver observer;
    final @Nullable RequestHandler handler;
    final @Nullable ConnectionHandlerFactory factory;
    final @Nullable CredentialVerifier verifier;
    final @Nullable TlsSettings tls;
    final ByteBufAllocator allocator;

    @Nullable
    ConnectAttemptState attempt;

    @Nullable
    PreparationBytes preparationBytes;

    final AtomicReference<Runnable> terminated = new AtomicReference<>(() -> {});

    @Nullable
    Promise<@Nullable Void> released;

    @Nullable
    UnreleasedHandlers unreleased;

    HostResolver resolver = HostResolver.SYSTEM;
    Transport transport = Transport.tcp();

    enum Role {
        CLIENT,
        SERVER
    }

    interface PreparationObserver {
        void ready(NettyStrandConnection connection);

        void failed(PreparationFailure failure);

        default void rejected(final PreparationFailure failure) {
            failed(failure);
        }
    }

    static final class TlsSettings {
        final SSLContext context;
        final TlsSizes sizes;
        final @Nullable String clientHost;
        final int clientPort;

        TlsSettings(
                final SSLContext context,
                final TlsSizes sizes,
                final @Nullable String clientHost,
                final int clientPort) {
            this.context = context;
            this.sizes = sizes;
            this.clientHost = clientHost;
            this.clientPort = clientPort;
        }

        int packetBufferSize() {
            return sizes.packetBufferSize();
        }
    }

    Role role() {
        return connectionRole;
    }

    EventLoop eventLoop() {
        return loop;
    }

    ConnectionBudgets budgets() {
        return connectionBudgets;
    }

    long nanoTime() {
        return nanoClock.getAsLong();
    }

    void notifyReady(final NettyStrandConnection connection) {
        observer.ready(connection);
    }

    void notifyFailed(final PreparationFailure failure) {
        observer.failed(failure);
    }

    void notifyRejected(final PreparationFailure failure) {
        observer.rejected(failure);
    }

    InetAddress[] resolve(final String host) throws UnknownHostException {
        return resolver.resolve(host);
    }

    void bindAttemptState(final ConnectAttemptState state) {
        attempt = state;
    }

    ByteBuf allocateDirectBuffer(final int capacity) {
        return allocator.directBuffer(capacity);
    }

    SocketAddress peerAddress() {
        return remoteAddress;
    }

    void configureClientAttempt(
            final ConnectAttemptState state,
            final Promise<@Nullable Void> completion,
            final PreparationBytes bytes,
            final HostResolver hostResolver,
            final Transport selectedTransport) {
        bindAttemptState(state);
        this.released = completion;
        this.preparationBytes = bytes;
        this.resolver = hostResolver;
        this.transport = selectedTransport;
    }

    void configureServer(final @Nullable UnreleasedHandlers handlers, final Transport selectedTransport) {
        this.unreleased = handlers;
        this.transport = selectedTransport;
    }

    void onTerminated(final Runnable callback) {
        this.terminated.set(callback);
    }

    @Nullable
    TlsSettings tlsSettings() {
        return tls;
    }

    boolean hasTls() {
        return tls != null;
    }

    int packetBufferSize(final int plainBufferSize) {
        return tls == null ? plainBufferSize : tls.packetBufferSize();
    }

    boolean isWebSocketTransport() {
        return transport.isWebSocket();
    }

    @Nullable
    String webSocketPath() {
        return transport.path();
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

    boolean hasPreparationBytes() {
        return preparationBytes != null;
    }

    boolean tryReservePreparationBytes(final long bytes) {
        return preparationBytes == null || preparationBytes.tryReserve(bytes);
    }

    void releasePreparationBytes(final long bytes) {
        if (preparationBytes != null) {
            preparationBytes.release(bytes);
        }
    }

    void releaseAllPreparationBytes() {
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

    void terminate() {
        Objects.requireNonNull(terminated.get()).run();
    }

    ConnectionParams(
            final Role role,
            final EndpointConfig config,
            final SocketAddress remoteAddress,
            final EventLoop loop,
            final SerialExecutor executor,
            final Executor appExecutor,
            final ConnectionBudgets budgets,
            final ProgressSpace space,
            final long maxFrameSize,
            final long prepareByNanos,
            final long closeFinishNanos,
            final long writeQueueBytes,
            final LongSupplier nanoClock,
            final PreparationObserver observer,
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier,
            final @Nullable TlsSettings tls,
            final ByteBufAllocator allocator) {
        this.connectionRole = role;
        this.config = config;
        this.remoteAddress = remoteAddress;
        this.loop = loop;
        this.executor = executor;
        this.appExecutor = appExecutor;
        this.connectionBudgets = budgets;
        this.space = space;
        this.maxFrameSize = maxFrameSize;
        this.prepareByNanos = prepareByNanos;
        this.closeFinishNanos = closeFinishNanos;
        this.writeQueueBytes = writeQueueBytes;
        this.nanoClock = nanoClock;
        this.observer = observer;
        this.handler = handler;
        this.factory = factory;
        this.verifier = verifier;
        this.tls = tls;
        this.allocator = allocator;
    }
}
