package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketLifecycleTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static AppFixture fixture() {
        return AppFixture.plain();
    }

    private static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] body)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, body)).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(connection.request(Request.of(TYPE, body)).result());
        }
        return result;
    }

    private void startSilentAcceptLoop(final ServerSocket server) {
        final Thread accept = new Thread(
                () -> {
                    try {
                        for (; ; ) {
                            closeables.track(server.accept());
                        }
                    } catch (IOException e) {
                        if (!server.isClosed()) {
                            throw new UncheckedIOException(e);
                        }
                    }
                },
                "silent-server");
        accept.setDaemon(true);
        accept.start();
    }

    @Test
    void authenticationSucceedsAndFailsLikeTcp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> Objects.equals(credentials.mechanism(), "OK")
                        ? AuthenticationResult.accepted("alice")
                        : AuthenticationResult.rejected())
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket()));
        closeables.track(listener::close);

        final NettyStrandConnection accepted = AppFixture.get(fixture.clientBuilder()
                .credentials(Credentials.of("OK", new byte[] {1}))
                .build()
                .connect(AppFixture.loopback(listener), Transport.webSocket()));
        closeables.track(accepted::abort);
        softly.assertThat(requestWhenReady(fixture, accepted, new byte[] {1}).status())
                .isEqualTo(Status.OK);
        softly.assertThatThrownBy(() -> AppFixture.get(fixture.clientBuilder()
                        .credentials(Credentials.of("BAD", new byte[] {1}))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket())))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class)
                .extracting(
                        cause -> ((PreparationFailedException) cause).failure().stage())
                .isEqualTo(PreparationStage.AUTHENTICATION);
        softly.assertAll();
    }

    @Test
    void aConnectionStuckInTheUpgradeEndsByThePreparationDeadline()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final AtomicReference<PreparationFailure> failure = new AtomicReference<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .preparationDeadline(Duration.ofMillis(400))
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> {})
                .onConnectionFailure(failure::set)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        closeables.track(listener::close);

        try (Socket socket = new Socket(
                InetAddress.getLoopbackAddress(), AppFixture.loopback(listener).getPort())) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            socket.getOutputStream().write("GET /s HTTP/1.1\r\nHost: x\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();

            softly.assertThat(socket.getInputStream().read())
                    .as("서버가 기한이 지나 연결을 끊는다")
                    .isEqualTo(-1);
        }
        NettyWebSocketTest.awaitNotNull(failure);
        softly.assertThat(failure.get().stage()).isEqualTo(PreparationStage.UPGRADE);
        softly.assertThat(failure.get().cause()).isInstanceOf(PreparationDeadlineExceededException.class);
        softly.assertAll();
    }

    @Test
    void theClientPreparationDeadlineCoversTheUpgrade()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final ServerSocket silent = closeables.track(new ServerSocket(0, 4, InetAddress.getLoopbackAddress()));
        startSilentAcceptLoop(silent);

        softly.assertThatThrownBy(() -> AppFixture.get(fixture.clientBuilder()
                        .preparationDeadline(Duration.ofMillis(400))
                        .build()
                        .connect(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()),
                                Transport.webSocket())))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class)
                .extracting(cause -> ((PreparationFailedException) cause).failure())
                .satisfies(preparation -> {
                    softly.assertThat(preparation.stage()).isEqualTo(PreparationStage.UPGRADE);
                    softly.assertThat(preparation.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
                });
        softly.assertAll();
    }

    @Test
    void cancellingDuringTheUpgradeEndsTheAttemptAndReleasesTheChannel()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final ServerSocket silent = closeables.track(new ServerSocket(0, 4, InetAddress.getLoopbackAddress()));
        startSilentAcceptLoop(silent);
        final NettyConnectAttempt attempt = fixture.clientBuilder()
                .build()
                .connectAttempt(
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()),
                        Transport.webSocket("/s"));
        Thread.sleep(300);

        softly.assertThat(attempt.cancel()).isTrue();

        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class)
                .extracting(
                        cause -> ((PreparationFailedException) cause).failure().cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertAll();
    }

    @Test
    void oneServerRunsTcpAndWebSocketListenersAndShutdownClosesBoth()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener tcp = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.tcp()));
        final Listener webSocket = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection overTcp = AppFixture.get(client.connect(AppFixture.loopback(tcp), Transport.tcp()));
        final NettyStrandConnection overWs =
                AppFixture.get(client.connect(AppFixture.loopback(webSocket), Transport.webSocket("/s")));

        softly.assertThat(requestWhenReady(fixture, overTcp, new byte[] {1}).payload())
                .containsExactly(1);
        softly.assertThat(requestWhenReady(fixture, overWs, new byte[] {2}).payload())
                .containsExactly(2);
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isEqualTo(2);

        AppFixture.get(server.shutdown());
        AppFixture.get(server.resourcesTerminated());

        AppFixture.get(tcp.closed());
        AppFixture.get(webSocket.closed());
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        final CompletableFuture<?> bothEnded =
                CompletableFuture.allOf(fixture.resultFuture(overTcp.closed()), fixture.resultFuture(overWs.closed()));
        bothEnded.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        AppFixture.get(client.shutdown());
        softly.assertAll();
    }

    @Test
    void aWebSocketPortDoesNotAnswerATcpClientAndViceVersa()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> {})
                .build();
        final Listener tcp = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.tcp()));
        closeables.track(tcp::close);
        final Listener webSocket = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        closeables.track(webSocket::close);
        final NettyStrandClient client = fixture.clientBuilder()
                .preparationDeadline(Duration.ofSeconds(3))
                .build();

        softly.assertThatThrownBy(() -> AppFixture.get(client.connect(AppFixture.loopback(webSocket), Transport.tcp())))
                .isInstanceOf(ExecutionException.class);
        softly.assertThatThrownBy(
                        () -> AppFixture.get(client.connect(AppFixture.loopback(tcp), Transport.webSocket("/s"))))
                .isInstanceOf(ExecutionException.class);
        softly.assertAll();
    }
}
