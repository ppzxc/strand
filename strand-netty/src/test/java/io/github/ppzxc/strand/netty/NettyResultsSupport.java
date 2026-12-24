package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

final class NettyResultsSupport {
    private NettyResultsSupport() {}

    static NettyStrandConnection connect(
            final TrackedResources closeables, final AppFixture fixture, final RequestHandler handler)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(handler)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppSupport.anyLoopback()));
        closeables.track(listener::close);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
    }

    static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("조건이 충족되지 않았다");
            }
            Thread.sleep(5);
        }
    }

    static void respondOnlyToError(final IncomingRequest request) {
        if (Objects.equals(new String(request.payload(), StandardCharsets.UTF_8), "err")) {
            request.respond(Status.INTERNAL, AppSupport.bytes("bad"));
        }
    }

    static void recordAndFailListener(final List<String> threads) {
        threads.add(Thread.currentThread().getName());
        throw new IllegalStateException("listener boom");
    }
}
