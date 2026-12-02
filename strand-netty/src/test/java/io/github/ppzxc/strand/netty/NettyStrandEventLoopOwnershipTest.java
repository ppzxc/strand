package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Status;
import io.netty.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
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
    void listenAndConnectFuturesCompleteOnAnEventLoopOfTheAppGroup()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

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

        softly.assertThat(listenThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        softly.assertThat(connectThread.get(15, TimeUnit.SECONDS)).startsWith("nioEventLoopGroup");
        connection.abort();
        listener.close();
        softly.assertAll();
    }

    @Test
    void closingEverythingLeavesTheAppEventLoopGroupAndExecutorRunning()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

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

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(fixture.groupIsShuttingDown()).isFalse();
        softly.assertThat(fixture.poolIsShutdown()).isFalse();
        softly.assertThat(fixture.eventLoopProbe()).isEqualTo("alive");
        softly.assertAll();
    }

    @Test
    void anAbortedConnectionAlsoLeavesTheAppResourcesAlone()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        fixture = AppFixture.plain();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        connection.abort();

        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(fixture.groupIsShuttingDown()).isFalse();
        softly.assertThat(fixture.poolIsShutdown()).isFalse();
        listener.close();
        softly.assertAll();
    }
}
