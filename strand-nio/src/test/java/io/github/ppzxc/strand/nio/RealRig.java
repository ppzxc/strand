package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RealRig implements AutoCloseable {
    private final AppFixture appFixture;
    private final RealRigServer serverSide;
    private final PausableRelay transport;
    private final RealRigClient clientSide;

    RealRig(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.Builder settings = new AppFixture.Builder()
                .frame(frame -> frame.maxSize(1L << 20))
                .payload(payload -> payload.bodyBytes(1 << 20));
        this.appFixture = tls ? settings.tls() : settings.plain();
        this.serverSide = new RealRigServer(appFixture);
        this.transport =
                new PausableRelay(((InetSocketAddress) serverSide.listener().localAddress()).getPort());
        this.clientSide = new RealRigClient(appFixture, transport, tls);
        awaitServerHandler();
    }

    AppFixture fixture() {
        return appFixture;
    }

    RealRigServer server() {
        return serverSide;
    }

    PausableRelay relay() {
        return transport;
    }

    RealRigClient client() {
        return clientSide;
    }

    private void awaitServerHandler() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final byte[] emptyBody = new byte[0];
        final Request probeRequest = Request.of(AppFixture.TYPE, emptyBody);
        for (int attempt = 0; attempt < 100; attempt++) {
            final NioStrandConnection connection = clientSide.connection();
            final RequestHandle probe = connection.request(probeRequest);
            IncomingRequest request = null;
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
            while (request == null && !probe.result().isDone() && System.nanoTime() < limit) {
                request = serverSide.received().poll(5, TimeUnit.MILLISECONDS);
            }
            if (request != null) {
                request.respond(Status.OK, emptyBody);
            }
            awaitTrue(() -> probe.result().isDone());
            if (request != null) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    static void awaitTrue(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다린 조건이 되지 않았다");
            }
            TimeUnit.MILLISECONDS.sleep(5);
        }
    }

    @Override
    public void close() {
        clientSide.connection().abort();
        transport.close();
        serverSide.listener().close();
        appFixture.close();
    }
}
