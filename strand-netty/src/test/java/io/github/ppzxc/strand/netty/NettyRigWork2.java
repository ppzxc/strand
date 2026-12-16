package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@SuppressWarnings("PMD.LoosePackageCoupling")
class NettyRigWork2 extends NettyRigWork {
    NettyRigSetup setup() {
        final long resolveTaskLimit = fixture.resolveTaskLimit();
        return new NettyRigSetup(
                channel, params, ready, owner, target, resolveTaskLimit, fixture, Objects.requireNonNull(connection));
    }

    void registerChannel() throws InterruptedException {
        loop.register(channel).sync();
    }

    RequestHandle request(final Request request) {
        return requireConnection().request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return requireConnection().request(request, options);
    }

    void prepare() throws IOException, InterruptedException, ExecutionException, TimeoutException {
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
        target = new InetSocketAddress(
                InetAddress.getLoopbackAddress(), requireListener().getLocalPort());
        params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                ConnectionParams.Role.CLIENT,
                                config,
                                target,
                                loop,
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                clock::get),
                        ConnectionAssemblies.tail(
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
                                ByteBufAllocator.DEFAULT)),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20);
        channel.config().setTcpNoDelay(true);
        connection = new NettyStrandConnection(params, channel);
    }

    static NettyRig idle() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyRig rig = new NettyRig();
        boolean prepared = false;
        try {
            rig.prepare();
            prepared = true;
        } finally {
            if (!prepared) {
                ReleaseRig.release(rig);
            }
        }
        return rig;
    }

    static NettyRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyRig rig = new NettyRig();
        boolean started = false;
        try {
            rig.start();
            started = true;
        } finally {
            if (!started) {
                ReleaseRig.release(rig);
            }
        }
        return rig;
    }

    void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    void closeGate() throws InterruptedException {
        final CountDownLatch entered = new CountDownLatch(1);
        gateRelease = new CountDownLatch(1);
        gateHeld = true;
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
        final boolean held = gateHeld;
        gateHeld = false;
        if (held && release != null) {
            release.countDown();
        }
    }

    private static final class ReleaseRig {
        static void release(final NettyRig rig) throws IOException {
            rig.close();
        }
    }
}
