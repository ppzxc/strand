package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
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
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NettyRig implements AutoCloseable {
    static final int TYPE = AppFixture.TYPE;
    private static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);

    final AppFixture fixture = AppFixture.plain();
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    final LimitedChannel channel = new LimitedChannel();
    final EventLoop loop = fixture.nextEventLoop();

    @Nullable
    PeerLink peer;

    @Nullable
    NettyStrandConnection connection;

    private @Nullable ServerSocket listener;
    private final Set<Long> sentinelStreams = Collections.synchronizedSet(new HashSet<>());
    private @Nullable CountDownLatch gateRelease;

    OwnerBudgets owner;

    InetSocketAddress target;
    final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
    private EndpointConfig config;
    ConnectionParams params;

    static final class LimitedChannel extends StrandChannel {
        private final AtomicLong capacity = new AtomicLong(Long.MAX_VALUE);
        private final AtomicLong written = new AtomicLong();
        private final AtomicLong stalls = new AtomicLong();
        private final AtomicBoolean failing = new AtomicBoolean();

        void setCapacity(final long bytes) {
            capacity.set(bytes);
        }

        void failWrites() {
            failing.set(true);
        }

        long writtenBytes() {
            return written.get();
        }

        long stallCount() {
            return stalls.get();
        }

        LimitedChannel(final SocketChannel accepted) {
            super(null, accepted);
        }

        LimitedChannel() {
            super();
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            if (failing.get()) {
                throw new IOException("시험이 쓰기를 실패시킨다");
            }
            final int wanted = bytes.remaining();
            final int allowed = (int) Math.min(capacity.get(), wanted);
            int count = 0;
            if (allowed > 0) {
                final ByteBuffer limited = bytes.duplicate();
                limited.limit(bytes.position() + allowed);
                count = super.writeAttempt(limited);
                bytes.position(bytes.position() + count);
                capacity.addAndGet(-count);
                written.addAndGet(count);
            }
            if (wanted > 0 && count < wanted) {
                stalls.incrementAndGet();
            }
            return count;
        }
    }

    private NettyRig() {}

    NettyRigSetup setup() {
        final long resolveTaskLimit = fixture.resolveTaskLimit();
        return new NettyRigSetup(
                channel, params, ready, owner, target, resolveTaskLimit, fixture, Objects.requireNonNull(connection));
    }

    void registerChannel() throws InterruptedException {
        loop.register(channel).sync();
    }

    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    private void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        prepare();
        connection.startClient(target);
        listener.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        peer = new PeerLink(Endpoint.server(config), listener.accept());
        ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private void prepare() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        config = EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24);
        owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        target = new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                config,
                target,
                loop,
                new SerialExecutor(fixture.executor),
                fixture.executor,
                budgets,
                space,
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20,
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
                null,
                null,
                null,
                null,
                ByteBufAllocator.DEFAULT);
        channel.config().setTcpNoDelay(true);
        connection = new NettyStrandConnection(params, channel);
    }

    static NettyRig idle() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyRig rig = new NettyRig();
        try {
            rig.prepare();
        } catch (Exception | Error e) {
            rig.close();
            throw e;
        }
        return rig;
    }

    static NettyRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyRig rig = new NettyRig();
        try {
            rig.start();
        } catch (Exception | Error e) {
            rig.close();
            throw e;
        }
        return rig;
    }

    void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    void closeGate() throws InterruptedException {
        final CountDownLatch entered = new CountDownLatch(1);
        gateRelease = new CountDownLatch(1);
        final CountDownLatch release = gateRelease;
        loop.execute(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        if (!entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("이벤트 루프가 문 앞에 서지 않았다");
        }
    }

    void openGate() {
        final CountDownLatch release = gateRelease;
        gateRelease = null;
        if (release != null) {
            release.countDown();
        }
    }

    void inSameStep(final Runnable before, final byte[] input)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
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

    long written() {
        return channel.writtenBytes();
    }

    long stalls() {
        return channel.stallCount();
    }

    void writeCapacity(final long bytes) {
        channel.setCapacity(bytes);
    }

    void failWrites() {
        channel.failWrites();
    }

    List<Long> peerRequestStreams() {
        final List<Long> streams = new ArrayList<>(peer.requestStreams());
        streams.removeAll(sentinelStreams);
        return streams;
    }

    List<long[]> peerResets() {
        final List<long[]> resets = new ArrayList<>();
        for (final long[] reset : peer.resets()) {
            if (!sentinelStreams.contains(reset[0])) {
                resets.add(reset);
            }
        }
        return resets;
    }

    List<Event.Kind> peerEventKinds() {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : peer.events()) {
            if (!sentinelStreams.contains(event.streamId())) {
                kinds.add(event.kind());
            }
        }
        return kinds;
    }

    void peerRespond(final long streamId, final int status, final byte[] body) {
        peer.run(endpoint -> endpoint.respond(streamId, status, body));
    }

    void peerHangsUp() {
        peer.disconnect();
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return result(connection.closed());
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    byte[] detachedResponse(final long streamId, final int status, final byte[] body) {
        return peer.runDetached(endpoint -> endpoint.respond(streamId, status, body));
    }

    void settle() throws InterruptedException, ExecutionException, TimeoutException {
        final int before = peer.requestStreams().size();
        final RequestHandle sentinel = connection.request(Request.of(TYPE, new byte[0]));
        awaitTrue(() -> peer.requestStreams().size() > before);
        final long stream = peer.requestStreams().get(before);
        sentinelStreams.add(stream);
        peerRespond(stream, Status.OK, new byte[0]);
        awaitTrue(() -> sentinel.result().isDone());
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다린 조건이 되지 않았다");
            }
            Thread.sleep(2);
        }
    }

    @Override
    public void close() throws IOException {
        openGate();
        if (connection != null) {
            connection.abort();
        }
        if (peer != null) {
            peer.close();
        }
        if (listener != null) {
            listener.close();
        }
        fixture.close();
    }
}
