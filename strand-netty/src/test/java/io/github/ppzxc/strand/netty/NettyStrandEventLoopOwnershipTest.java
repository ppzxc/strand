package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Status;
import io.netty.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandEventLoopOwnershipTest {
    private @Nullable AppFixture fixture;

    @AfterEach
    void cleanUp() {
        if (fixture != null) {
            fixture.close();
        }
    }

    private static CompletableFuture<String> completionThread(final Future<?> future) {
        final CompletableFuture<String> thread = new CompletableFuture<>();
        future.addListener(done -> thread.complete(Thread.currentThread().getName()));
        return thread;
    }

    @Test
    void listenAndConnectFuturesCompleteOnAnEventLoopOfTheAppGroup() throws Exception {
        fixture = AppFixture.plain();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Future<Listener> listening = server.listen(AppFixture.anyLoopback());
        final CompletableFuture<String> listenThread = completionThread(listening);
        final Listener listener = AppFixture.get(listening);
        final Future<NettyStrandConnection> connecting =
                fixture.clientBuilder().build().connect(AppFixture.loopback(listener));
        final CompletableFuture<String> connectThread = completionThread(connecting);
        final NettyStrandConnection connection = AppFixture.get(connecting);

        assertThat(listenThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        assertThat(connectThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        connection.abort();
        listener.close();
    }

    @Test
    void closingEverythingLeavesTheAppEventLoopGroupAndExecutorRunning() throws Exception {
        fixture = AppFixture.plain();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        fixture.requestWhenServed(connection, Request.of(TYPE, new byte[0]));

        connection.close();
        final CloseNotice notice = fixture.result(connection.closed());
        fixture.result(AppFixture.get(accepted).closed());
        listener.close();

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(fixture.group.isShuttingDown()).isFalse();
        assertThat(fixture.pool.isShutdown()).isFalse();
        assertThat(fixture.group.submit(() -> "alive").get(15, TimeUnit.SECONDS))
                .isEqualTo("alive");
    }

    @Test
    void anAbortedConnectionAlsoLeavesTheAppResourcesAlone() throws Exception {
        fixture = AppFixture.plain();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        connection.abort();

        assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(fixture.group.isShuttingDown()).isFalse();
        assertThat(fixture.pool.isShutdown()).isFalse();
        listener.close();
    }
}
