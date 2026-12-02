package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.Promise;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyListenerCloseTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private Listener listen(final NettyStrandServer server)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void closedIsNotDoneBeforeCloseAndCompletesAfterTheListeningSocketIsReleased()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();

        softly.assertThat(listener.closed().isDone()).isFalse();
        listener.close();
        AppFixture.get(listener.closed());

        try (ServerSocketChannel again = ServerSocketChannel.open()) {
            again.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            again.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            softly.assertThat(again.isOpen()).isTrue();
        }
        softly.assertThat(((InetSocketAddress) listener.localAddress()).getPort())
                .isEqualTo(port);
        softly.assertAll();
    }

    @Test
    void closeIsIdempotentAndEveryClosedViewCompletes()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());

        listener.close();
        listener.close();
        AppFixture.get(listener.closed());
        listener.close();

        assertThat(listener.closed().isSuccess()).isTrue();
    }

    @Test
    void closedViewCannotBeForgedOrCancelledByTheApp()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());

        assertThat(((Promise<@Nullable Void>) listener.closed()).trySuccess(null)
                        && !listener.closed().isDone()
                        && !listener.closed().cancel(true)
                        && !listener.closed().isCancelled())
                .as("completing one observer view must not forge a later close view")
                .isTrue();
        listener.close();
        AppFixture.get(listener.closed());
    }

    @Test
    void closedCompletesEvenWhenTheAppExecutorRejectsEverything()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());
        fixture.rejectExecutorTasks();

        listener.close();

        AppFixture.get(listener.closed());
        assertThat(listener.closed().isSuccess()).isTrue();
    }

    @Test
    void registeredActiveConnectionsSurviveListenerCloseAndClosedDoesNotWaitForThem()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final Listener listener = listen(acceptingServer(server)
                .handler(request -> request.respond(Status.OK, bytes("still")))
                .build());
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);

        listener.close();
        AppFixture.get(listener.closed());

        softly.assertThat(connection.closed().isDone()).isFalse();
        final RequestResult result = clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("q")));
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(new String(result.payload(), StandardCharsets.UTF_8)).isEqualTo("still");
        softly.assertAll();
    }

    @Test
    void aConnectionStillPreparingWhenTheListenerClosesIsKept()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> connecting =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        softly.assertThat(authStarted.await(15, TimeUnit.SECONDS)).isTrue();

        listener.close();
        AppFixture.get(listener.closed());
        softly.assertThat(connecting.isDone()).isFalse();
        finishAuth.complete(null);

        final NettyStrandConnection connection = connecting.get(15, TimeUnit.SECONDS);
        closeables.track(connection::abort);
        softly.assertThat(connection.closed().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void aNewConnectionAfterCloseIsNotAccepted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(server).handler(r -> {}).build());
        listener.close();
        AppFixture.get(listener.closed());
        final NettyStrandClient client = clientFixture.clientBuilder().build();

        assertThatThrownBy(() -> AppFixture.get(client.connect(AppFixture.loopback(listener))))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
    }

    @Test
    void anAcceptedChannelThatRacesTheCloseIsCleanedUpAndNeverRegistered()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final NettyStrandServer.Acceptor acceptor = server.new Acceptor();
        final EmbeddedChannel listening = new EmbeddedChannel(acceptor);
        closeables.track(listening::finishAndReleaseAll);
        final ChannelHandlerContext context = listening.pipeline().context(acceptor);
        softly.assertThat(listening.close().isSuccess()).isTrue();
        final SocketChannel socket = closeables.track(SocketChannel.open());

        acceptor.channelRead(context, new StrandChannel(listening, socket));

        softly.assertThat(socket.isOpen()).isFalse();
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aListenerThatWasNeverRegisteredIsClosedAtOnceAndKeepsOneCompletion()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(AppFixture.plain());
        final StrandServerChannel channel = new StrandServerChannel();
        final Listener listener = new Listener(channel, fixture.nextEventLoop());

        softly.assertThat(listener.closed().isDone()).isFalse();
        listener.close();
        listener.close();

        softly.assertThat(listener.closed().isSuccess()).isTrue();
        softly.assertThat(channel.isOpen()).isFalse();
        softly.assertAll();
    }
}
