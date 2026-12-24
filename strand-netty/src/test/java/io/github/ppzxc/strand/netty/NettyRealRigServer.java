package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

final class NettyRealRigServer {
    private final NettyStrandServer server;
    private final BlockingQueue<IncomingRequest> received;
    private final NettyStrandConnection connection;

    NettyRealRigServer(
            final NettyStrandServer server,
            final BlockingQueue<IncomingRequest> received,
            final NettyStrandConnection connection) {
        this.server = server;
        this.received = received;
        this.connection = connection;
    }

    void awaitServerHandler() throws InterruptedException {
        final byte[] empty = new byte[0];
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle probe = connection.request(Request.of(AppFixture.TYPE, empty));
            IncomingRequest request = null;
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
            while (request == null && !probe.result().isDone() && System.nanoTime() < limit) {
                request = received.poll(5, TimeUnit.MILLISECONDS);
            }
            if (request != null) {
                request.respond(Status.OK, empty);
            }
            NettyRigSupport.awaitTrue(() -> probe.result().isDone());
            if (request != null) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    @Nullable
    IncomingRequest pollReceived(final long timeout, final TimeUnit unit) throws InterruptedException {
        return received.poll(timeout, unit);
    }

    long currentUsage(final Resource resource) {
        return server.resourceUsage(resource).current();
    }

    long highWater(final Resource resource) {
        return server.resourceUsage(resource).highWater();
    }
}
