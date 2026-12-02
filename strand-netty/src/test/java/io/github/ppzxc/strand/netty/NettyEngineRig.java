package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NettyEngineRig implements AutoCloseable {
    static final int TYPE = AppFixture.TYPE;
    private static final int SMALL_BUFFER = 4096;
    private static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);

    final AppFixture fixture;
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    final StubChannel channel;
    final EventLoop loop;
    final NettyStrandConnection connection;
    final OwnerBudgets owner;

    @Nullable
    PeerLink peer;

    private Socket peerSocket;
    private final AtomicInteger floodedFrameCount = new AtomicInteger();
    private final ConnectionParams.Role role;
    private final EndpointConfig peerConfig;
    private final Set<Long> ignoredStreams = Collections.synchronizedSet(new HashSet<>());
    private @Nullable ServerSocket clientListener;
    private @Nullable ServerSocketChannel serverListener;
    private Socket serverSideSocket;
    private final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();

    static final class StubChannel extends StrandChannel {
        private final AtomicLong capacityBytes = new AtomicLong(Long.MAX_VALUE);
        private final AtomicLong totalWrittenBytes = new AtomicLong();
        private final AtomicLong stalledWriteCount = new AtomicLong();
        private final ByteArrayOutputStream swallowed = new ByteArrayOutputStream();
        private final AtomicBoolean failing = new AtomicBoolean();
        private final AtomicBoolean muted = new AtomicBoolean();
        private final AtomicReference<@Nullable UnsupportedOperationException> unexpected = new AtomicReference<>();

        StubChannel() {
            super();
        }

        StubChannel(final SocketChannel accepted) {
            super(null, accepted);
        }

        void capacity(final long bytes) {
            capacityBytes.set(bytes);
        }

        void addCapacity(final long bytes) {
            capacityBytes.updateAndGet(current -> current > Long.MAX_VALUE - bytes ? Long.MAX_VALUE : current + bytes);
        }

        long written() {
            return totalWrittenBytes.get();
        }

        long stalls() {
            return stalledWriteCount.get();
        }

        void failWrites() {
            failing.set(true);
        }

        void mute() {
            muted.set(true);
        }

        void failWritesUnexpectedly(final UnsupportedOperationException error) {
            unexpected.set(error);
        }

        synchronized byte[] swallowedBytes() {
            final byte[] bytes = swallowed.toByteArray();
            swallowed.reset();
            return bytes;
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            final UnsupportedOperationException error = unexpected.get();
            if (error != null) {
                throw error;
            }
            if (failing.get()) {
                throw new IOException("시험이 쓰기를 실패시킨다");
            }
            final int wanted = bytes.remaining();
            if (muted.get()) {
                synchronized (this) {
                    final byte[] copy = new byte[wanted];
                    bytes.get(copy);
                    swallowed.write(copy, 0, copy.length);
                }
                totalWrittenBytes.addAndGet(wanted);
                return wanted;
            }
            final int allowed = (int) Math.min(capacityBytes.get(), wanted);
            int count = 0;
            if (allowed > 0) {
                final ByteBuffer limited = bytes.duplicate();
                limited.limit(bytes.position() + allowed);
                count = super.writeAttempt(limited);
                bytes.position(bytes.position() + count);
                capacityBytes.addAndGet(-count);
                totalWrittenBytes.addAndGet(count);
            }
            if (wanted > 0 && count < wanted) {
                stalledWriteCount.incrementAndGet();
            }
            return count;
        }
    }

    static final class Tuning {
        UnaryOperator<EndpointConfig> endpointUpdater = c -> c;
        UnaryOperator<EndpointConfig> peerUpdater = c -> c;
        long closeFinishNanos = TimeUnit.SECONDS.toNanos(5);
        long writeQueueLimit = 64L << 20;
        long requestLimit = 8;

        @CanIgnoreReturnValue
        Tuning perConnection(final long value) {
            this.requestLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        Tuning config(final UnaryOperator<EndpointConfig> value) {
            this.endpointUpdater = value;
            return this;
        }

        @CanIgnoreReturnValue
        Tuning peerConfig(final UnaryOperator<EndpointConfig> value) {
            this.peerUpdater = value;
            return this;
        }

        EndpointConfig configure(final EndpointConfig value) {
            return endpointUpdater.apply(value);
        }

        EndpointConfig configurePeer(final EndpointConfig value) {
            return peerUpdater.apply(value);
        }

        @CanIgnoreReturnValue
        Tuning closeFinish(final Duration value) {
            this.closeFinishNanos = value.toNanos();
            return this;
        }

        @CanIgnoreReturnValue
        Tuning writeQueueBytes(final long value) {
            this.writeQueueLimit = value;
            return this;
        }
    }

    private NettyEngineRig(
            final ConnectionParams.Role role, final @Nullable RequestHandler handler, final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        this.role = role;
        this.fixture =
                new AppFixture.LimitSpec().perConnection(tuning.requestLimit).plain();
        this.loop = fixture.nextEventLoop();
        final EndpointConfig config = tuning.configure(EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24));
        this.peerConfig = tuning.configurePeer(config);
        this.owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final InetSocketAddress target;
        if (role == ConnectionParams.Role.CLIENT) {
            clientListener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            target = new InetSocketAddress(InetAddress.getLoopbackAddress(), clientListener.getLocalPort());
            channel = new StubChannel();
            channel.config().setOption(ChannelOption.SO_RCVBUF, SMALL_BUFFER);
        } else {
            serverListener = ServerSocketChannel.open();
            Objects.requireNonNull(serverListener).setOption(StandardSocketOptions.SO_RCVBUF, SMALL_BUFFER);
            Objects.requireNonNull(serverListener).bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final int port = Objects.requireNonNull(serverListener).socket().getLocalPort();
            serverSideSocket = new Socket();
            serverSideSocket.setSendBufferSize(SMALL_BUFFER);
            serverSideSocket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            channel = new StubChannel(Objects.requireNonNull(serverListener).accept());
            target = new InetSocketAddress(InetAddress.getLoopbackAddress(), serverSideSocket.getLocalPort());
        }
        channel.config().setTcpNoDelay(true);
        final ConnectionParams params = new ConnectionParams(
                role,
                config,
                target,
                loop,
                new SerialExecutor(fixture.executor),
                fixture.executor,
                budgets,
                space,
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                tuning.closeFinishNanos,
                tuning.writeQueueLimit,
                clock::get,
                new ConnectionParams.PreparationObserver() {
                    @Override
                    public void ready(final NettyStrandConnection value) {
                        ready.complete(value);
                    }

                    @Override
                    public void failed(final PreparationFailure failure) {
                        ready.completeExceptionally(failure.cause());
                    }
                },
                handler,
                null,
                role == ConnectionParams.Role.SERVER ? credentials -> AuthenticationResult.accepted("peer") : null,
                null,
                ByteBufAllocator.DEFAULT);
        this.connection = new NettyStrandConnection(params, channel);
    }

    private void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        if (role == ConnectionParams.Role.CLIENT) {
            connection.startClient(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), clientListener.getLocalPort()));
            clientListener.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            peerSocket = clientListener.accept();
            peerSocket.setSendBufferSize(SMALL_BUFFER);
            peer = new PeerLink(Endpoint.server(peerConfig), peerSocket);
            ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } else {
            connection.startServer();
            peerSocket = serverSideSocket;
            peer = new PeerLink(Endpoint.client(peerConfig), serverSideSocket);
            peer.run(endpoint -> {});
            NettyRig.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
        }
    }

    static NettyEngineRig client(final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.CLIENT, null, tuning);
        rig.startOrClose();
        return rig;
    }

    static NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return client(new Tuning());
    }

    static NettyEngineRig server(final RequestHandler handler, final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.SERVER, handler, tuning);
        rig.startOrClose();
        return rig;
    }

    StubChannel testChannel() {
        return channel;
    }

    NettyStrandConnection testConnection() {
        return connection;
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return result(connection.closed());
    }

    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    void closeConnection() {
        connection.close();
    }

    void awaitPeerEnded() throws InterruptedException {
        NettyRig.awaitTrue(peer::ended);
    }

    List<Event.Kind> peerEventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    void fireReadFailure(final IOException failure) throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> channel.pipeline().fireExceptionCaught(failure));
    }

    void failWrites() {
        channel.failWrites();
    }

    void failWritesUnexpectedly(final UnsupportedOperationException failure) {
        channel.failWritesUnexpectedly(failure);
    }

    long ownerUsage(final Resource resource) {
        return owner.usage(resource).current();
    }

    void advanceClock(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    void muteWrites() {
        channel.mute();
    }

    byte[] swallowedBytes() {
        return channel.swallowedBytes();
    }

    void writeCapacity(final long bytes) {
        channel.capacity(bytes);
    }

    void addWriteCapacity(final long bytes) {
        channel.addCapacity(bytes);
    }

    long writtenBytes() {
        return channel.written();
    }

    boolean autoReadEnabled() {
        return channel.config().isAutoRead();
    }

    byte[] receivePeer(final byte[] bytes) {
        return peer.runDetached(endpoint -> EndpointFeed.receive(endpoint, bytes));
    }

    void requestPeer(final byte[] body) {
        if (peer == null) {
            throw new AssertionError("peer is not started");
        }
        peer.run(endpoint -> endpoint.request(TYPE, body));
    }

    private void startOrClose() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try {
            start();
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    void tick(final long milliseconds) throws InterruptedException, ExecutionException, TimeoutException {
        clock.addAndGet(Duration.ofMillis(milliseconds).toNanos());
        step();
    }

    void step() throws InterruptedException, ExecutionException, TimeoutException {
        inject(new byte[0]);
    }

    void inject(final byte[] bytes) throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(bytes)));
    }

    void peerClose(final int code) throws InterruptedException, ExecutionException, TimeoutException {
        inject(peer.runDetached(endpoint -> endpoint.close(code)));
    }

    void inSameStep(final Runnable before, final byte[] input)
            throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {
            before.run();
            channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(input));
        });
    }

    void onLoop(final Runnable task) throws InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        loop.execute(() -> {
            try {
                task.run();
                done.complete(null);
            } catch (RuntimeException | Error e) {
                done.completeExceptionally(e);
            }
        });
        done.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void settleLoop() throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {});
    }

    void awaitStalls(final long count) throws InterruptedException {
        NettyRig.awaitTrue(() -> channel.stalls() >= count);
    }

    void peerHangsUp() {
        peer.disconnect();
    }

    CompletableFuture<@Nullable Void> flood(final int count, final IntFunction<byte[]> frameOf) {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        final OutputStream out = peerSocket.getOutputStream();
                        for (int index = 0; index < count; index += 100) {
                            final ByteArrayOutputStream batch = new ByteArrayOutputStream();
                            final int end = Math.min(count, index + 100);
                            for (int i = index; i < end; i++) {
                                batch.write(frameOf.apply(i));
                            }
                            out.write(batch.toByteArray());
                            floodedFrameCount.addAndGet(end - index);
                        }
                        out.flush();
                        done.complete(null);
                    } catch (IOException e) {
                        done.completeExceptionally(e);
                    }
                },
                "engine-rig-flood");
        thread.setDaemon(true);
        thread.start();
        return done;
    }

    int flooded() {
        return floodedFrameCount.get();
    }

    boolean closed() {
        return connection.closed().isDone();
    }

    List<Long> peerRequestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(ignoredStreams);
        return streams;
    }

    List<Long> awaitPeerRequests(final int count) throws InterruptedException {
        NettyRig.awaitTrue(() -> peerRequestStreams().size() >= count);
        return peerRequestStreams();
    }

    void peerRespond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    @Override
    public void close() throws IOException {
        connection.abort();
        if (peer != null) {
            peer.close();
        }
        if (clientListener != null) {
            clientListener.close();
        }
        if (serverListener != null) {
            serverListener.close();
        }
        fixture.close();
    }
}
