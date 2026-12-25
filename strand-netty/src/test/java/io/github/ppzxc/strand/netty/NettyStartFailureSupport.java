package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

final class NettyStartFailureSupport {
    private NettyStartFailureSupport() {}

    static int readAfterConnect(final Listener listener) throws IOException {
        try (Socket socket = new Socket(
                InetAddress.getLoopbackAddress(), AppSupport.loopback(listener).getPort())) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            return socket.getInputStream().read();
        }
    }

    static long used(final Function<Resource, ResourceUsage> usage) {
        return EnumSet.range(Resource.OUTGOING_REQUESTS, Resource.FACTORY_TASKS).stream()
                .mapToLong(resource -> usage.apply(resource).current())
                .sum();
    }

    static void runTasksLeftIn(final EventLoopGroup group, final Duration latest)
            throws InterruptedException, ExecutionException, TimeoutException {
        final List<Future<?>> probes = new ArrayList<>();
        group.forEach(loop -> probes.add(loop.schedule(() -> {}, latest.toMillis() + 1, TimeUnit.MILLISECONDS)));
        for (final Future<?> probe : probes) {
            probe.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    static void shutdown(final EventLoopGroup group) {
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }

    static final class ExhaustibleGroup extends NioEventLoopGroup {
        private final AtomicBoolean exhausted;

        ExhaustibleGroup(final AtomicBoolean exhausted) {
            super(2);
            this.exhausted = exhausted;
        }

        @Override
        public EventLoop next() {
            if (exhausted.get()) {
                throw new IllegalStateException("no event loop");
            }
            return super.next();
        }
    }
}
