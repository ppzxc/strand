package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class NettyWebSocketSupport {
    static final String WEBSOCKET_PATH = "/strand";

    static final String SUBPROTOCOL = "strand";

    private NettyWebSocketSupport() {}

    static AppFixture fixture() {
        return AppFixture.plain();
    }

    static NettyStrandServer echoServer(
            final AppFixture fixture, final @Nullable AtomicReference<PreparationFailure> failure) {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        return builder.build();
    }

    static Listener listen(final TrackedResources closeables, final NettyStrandServer server, final Transport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), transport));
        closeables.track(listener::close);
        return listener;
    }

    static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] body)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, body)).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(connection.request(Request.of(TYPE, body)).result());
        }
        return result;
    }

    static <T> void awaitNotNull(final AtomicReference<T> reference)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (reference.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        assertThat(reference.get()).as("기다리던 값").isNotNull();
    }

    static void withContextClassLoader(final ClassLoader loader, final Runnable action) {
        final Thread thread = Thread.currentThread();
        final ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            action.run();
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    static AuthenticationResult authenticateOkMechanism(final Credentials credentials) {
        return Objects.equals(credentials.mechanism(), "OK")
                ? AuthenticationResult.accepted("alice")
                : AuthenticationResult.rejected();
    }
}
