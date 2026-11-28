package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioListenerCloseTest {

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    private NioStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private Listener listen(final NioStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void closedIsNotDoneBeforeCloseAndCompletesAfterTheListeningSocketIsReleased() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();

        assertThat(listener.closed().toCompletableFuture().isDone()).isFalse();
        listener.close();
        AppFixture.get(listener.closed());

        try (ServerSocketChannel again = ServerSocketChannel.open()) {
            again.setOption(java.net.StandardSocketOptions.SO_REUSEADDR, true);
            again.bind(new InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port));
            assertThat(again.isOpen()).isTrue();
        }
    }

    @Test
    void closeIsIdempotentAndClosedKeepsTheSameCompletion() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());

        listener.close();
        listener.close();
        AppFixture.get(listener.closed());
        listener.close();

        assertThat(listener.closed().toCompletableFuture().isDone()).isTrue();
    }

    @Test
    void registeredActiveConnectionsSurviveListenerCloseAndClosedDoesNotWaitForThem() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final Listener listener = listen(acceptingServer(server)
                .handler(request -> request.respond(Status.OK, bytes("still")))
                .build());
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.add(connection::abort);

        listener.close();
        AppFixture.get(listener.closed());

        assertThat(connection.closed().isDone()).isFalse();
        final RequestResult result = clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("q")));
        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(new String(result.payload(), StandardCharsets.UTF_8)).isEqualTo("still");
    }

    @Test
    void aConnectionStillPreparingWhenTheListenerClosesIsKept() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch authStarted = new CountDownLatch(1);
        final CompletableFuture<Void> finishAuth = new CompletableFuture<>();
        final Listener listener = listen(server.serverBuilder()
                .authenticate(c -> {
                    authStarted.countDown();
                    finishAuth.get(30, TimeUnit.SECONDS);
                    return AuthenticationResult.accepted("p");
                })
                .handler(r -> {})
                .build());
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NioStrandConnection> connecting =
                client.connect(AppFixture.loopback(listener)).toCompletableFuture();
        assertThat(authStarted.await(15, TimeUnit.SECONDS)).isTrue();

        listener.close();
        AppFixture.get(listener.closed());
        assertThat(connecting.isDone()).isFalse();
        finishAuth.complete(null);

        final NioStrandConnection connection = connecting.get(15, TimeUnit.SECONDS);
        closeables.add(connection::abort);
        assertThat(connection.closed().isDone()).isFalse();
    }

    @Test
    void aNewConnectionAfterCloseIsNotAccepted() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(server).handler(r -> {}).build());
        listener.close();
        AppFixture.get(listener.closed());
        final NioStrandClient client = clientFixture.clientBuilder().build();

        assertThatThrownBy(() -> AppFixture.get(client.connect(AppFixture.loopback(listener))))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
    }

    @Test
    void closedWaitsForTheRacingAcceptedSocketToBeCleanedUp() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch inAdmit = new CountDownLatch(1);
        final CountDownLatch finishAdmit = new CountDownLatch(1);
        final AtomicBoolean admitTimedOut = new AtomicBoolean();
        final ServerSocketChannel server = ServerSocketChannel.open();
        closeables.add(server::close);
        server.bind(AppFixture.anyLoopback());
        final Listener listener = new Listener(
                server,
                server.getLocalAddress(),
                accepted -> {
                    inAdmit.countDown();
                    try {
                        admitTimedOut.set(!finishAdmit.await(30, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    PassageFactory.closeQuietly(accepted);
                },
                fixture.executor,
                TimeUnit.SECONDS.toNanos(5));
        closeables.add(listener::close);
        final SocketChannel client = SocketChannel.open(server.getLocalAddress());
        closeables.add(client::close);
        assertThat(inAdmit.await(15, TimeUnit.SECONDS)).isTrue();

        listener.close();

        assertThat(listener.closed().toCompletableFuture().isDone()).isFalse();
        finishAdmit.countDown();
        AppFixture.get(listener.closed());
        assertThat(admitTimedOut.get()).isFalse();
    }
}
