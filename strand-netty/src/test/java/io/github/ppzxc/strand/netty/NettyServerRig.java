package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.channels.ServerSocketChannel;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyServerRig implements AutoCloseable {
    private static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);

    private enum IgnoredPreparationObserver implements ConnectionParams.PreparationObserver {
        INSTANCE;

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void ready(final NettyStrandConnection value) {}

        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @Override
        public void failed(final PreparationFailure failure) {}
    }

    final AppFixture fixture = AppFixture.plain();
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    final NettyRig.LimitedChannel channel;
    final EventLoop loop = fixture.nextEventLoop();
    final PeerLink peer;
    final NettyStrandConnection connection;
    final OwnerBudgets owner;
    private final ServerSocketChannel listener;
    private final Socket socket;

    private @Nullable CountDownLatch gateRelease;
    private boolean gateHeld;

    NettyServerRig(final RequestHandler handler)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        this(handler, null);
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The test rig reads the OS-assigned ephemeral port from its bound ServerSocketChannel.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    NettyServerRig(final RequestHandler handler, final @Nullable UnaryOperator<Executor> wrapExecutor)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final EndpointConfig config = EndpointConfig.defaults()
                .knownTypes(Collections.singleton(AppFixture.TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24);
        owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        listener = ServerSocketChannel.open();
        listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        final int port = ((InetSocketAddress) listener.getLocalAddress()).getPort();
        socket = new Socket(InetAddress.getLoopbackAddress(), port);
        channel = new NettyRig.LimitedChannel(listener.accept());
        channel.config().setTcpNoDelay(true);
        final Executor appExecutor = fixture.applicationExecutor();
        final Executor executor = wrapExecutor == null ? appExecutor : wrapExecutor.apply(appExecutor);
        final ConnectionParams params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                ConnectionParams.Role.SERVER,
                                config,
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), socket.getLocalPort()),
                                loop,
                                new SerialExecutor(executor),
                                executor,
                                budgets,
                                space,
                                clock::get),
                        ConnectionAssemblies.tail(
                                IgnoredPreparationObserver.INSTANCE,
                                handler,
                                null,
                                credentials -> AuthenticationResult.accepted("peer"),
                                null,
                                ByteBufAllocator.DEFAULT)),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20);
        connection = new NettyStrandConnection(params, channel);
        connection.startServer();
        peer = new PeerLink(Endpoint.client(EndpointConfig.defaults().maxConcurrentStreams(8)), socket);
        peer.run(endpoint -> {});
        NettyRig.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
    }

    long peerRequest(final byte[] body) {
        final long[] ticket = new long[1];
        peer.run(endpoint -> ticket[0] = endpoint.request(AppFixture.TYPE, body));
        return ticket[0];
    }

    void peerCancel(final long ticket) {
        peer.run(endpoint -> endpoint.cancelRequest(ticket));
    }

    void writeCapacity(final long bytes) {
        channel.setCapacity(bytes);
    }

    long stalls() {
        return channel.stallCount();
    }

    void closeGate() throws InterruptedException {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        gateRelease = release;
        gateHeld = true;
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
        final boolean held = gateHeld;
        gateHeld = false;
        if (held && release != null) {
            release.countDown();
        }
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    long ownerUsed(final Resource resource) {
        return owner.usage(resource).current();
    }

    CloseNotice abortAndAwaitClose() throws InterruptedException, ExecutionException, TimeoutException {
        connection.abort();
        return fixture.result(connection.closed());
    }

    @Override
    public void close() throws IOException {
        openGate();
        connection.abort();
        peer.close();
        listener.close();
        fixture.close();
    }
}
