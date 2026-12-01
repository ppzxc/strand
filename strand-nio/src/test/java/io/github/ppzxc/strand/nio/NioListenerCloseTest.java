package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioListenerCloseTest {
    private final List<Runnable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        for (final Runnable closeable : closeables) {
            closeable.run();
        }
    }

    private static NioStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private Listener listen(final NioStrandServer server)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void closedIsNotDoneBeforeCloseAndCompletesAfterTheListeningSocketIsReleased()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final Listener listener =
                    listen(acceptingServer(fixture).handler(r -> {}).build());
            final int port = ((InetSocketAddress) listener.localAddress()).getPort();

            softly.assertThat(listener.closed().toCompletableFuture().isDone()).isFalse();
            listener.close();
            AppFixtureSupport.get(listener.closed());

            try (ServerSocketChannel again = ServerSocketChannel.open()) {
                again.setOption(StandardSocketOptions.SO_REUSEADDR, true);
                again.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
                softly.assertThat(again.isOpen()).isTrue();
            }
            softly.assertAll();
        }
    }

    @Test
    void closeIsIdempotentAndClosedKeepsTheSameCompletion()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final Listener listener =
                    listen(acceptingServer(fixture).handler(r -> {}).build());

            listener.close();
            listener.close();
            AppFixtureSupport.get(listener.closed());
            listener.close();

            assertThat(listener.closed().toCompletableFuture().isDone()).isTrue();
        }
    }

    @Test
    void registeredActiveConnectionsSurviveListenerCloseAndClosedDoesNotWaitForThem()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final Listener listener = listen(acceptingServer(server)
                        .handler(request -> request.respond(Status.OK, bytes("still")))
                        .build());
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final NioStrandConnection connection =
                        AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));
                closeables.add(connection::abort);

                listener.close();
                AppFixtureSupport.get(listener.closed());

                softly.assertThat(connection.closed().isDone()).isFalse();
                final RequestResult result = clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("q")));
                softly.assertThat(result.status()).isEqualTo(Status.OK);
                softly.assertThat(new String(result.payload(), StandardCharsets.UTF_8))
                        .isEqualTo("still");
                softly.assertAll();
            }
        }
    }

    @Test
    void aConnectionStillPreparingWhenTheListenerClosesIsKept()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final CountDownLatch authStarted = new CountDownLatch(1);
                final CompletableFuture<@Nullable Void> finishAuth = new CompletableFuture<>();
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
                        client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
                if (!authStarted.await(15, TimeUnit.SECONDS)) {
                    throw new AssertionError("authentication did not start");
                }

                listener.close();
                AppFixtureSupport.get(listener.closed());
                softly.assertThat(connecting.isDone()).isFalse();
                finishAuth.complete(null);

                final NioStrandConnection connection = connecting.get(15, TimeUnit.SECONDS);
                closeables.add(connection::abort);
                softly.assertThat(connection.closed().isDone()).isFalse();
                softly.assertAll();
            }
        }
    }

    @Test
    void aNewConnectionAfterCloseIsNotAccepted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture server = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final Listener listener =
                        listen(acceptingServer(server).handler(r -> {}).build());
                listener.close();
                AppFixtureSupport.get(listener.closed());
                final NioStrandClient client = clientFixture.clientBuilder().build();

                assertThatThrownBy(() -> AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener))))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(PreparationFailedException.class);
            }
        }
    }

    @Test
    void closedWaitsForTheRacingAcceptedSocketToBeCleanedUp()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
            final CountDownLatch inAdmit = new CountDownLatch(1);
            final CountDownLatch finishAdmit = new CountDownLatch(1);
            final AtomicBoolean admitTimedOut = new AtomicBoolean();
            try (final ServerSocketChannel server = ServerSocketChannel.open()) {
                server.bind(AppFixtureSupport.anyLoopback());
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
                try (final SocketChannel client = SocketChannel.open(server.getLocalAddress())) {
                    if (!client.isConnected()) {
                        throw new AssertionError("client did not connect");
                    }
                    if (!inAdmit.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("listener did not admit the connection");
                    }

                    listener.close();

                    softly.assertThat(listener.closed().toCompletableFuture().isDone())
                            .isFalse();
                    finishAdmit.countDown();
                    AppFixtureSupport.get(listener.closed());
                    softly.assertThat(admitTimedOut.get()).isFalse();
                    softly.assertAll();
                }
            }
        }
    }
}
