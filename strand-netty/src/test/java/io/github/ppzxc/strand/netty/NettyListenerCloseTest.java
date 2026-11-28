package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.StrandServerChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.Promise;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyListenerCloseTest {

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

    private static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    private Listener listen(final NettyStrandServer server) throws Exception {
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

        assertThat(listener.closed().isDone()).isFalse();
        listener.close();
        AppFixture.get(listener.closed());

        try (ServerSocketChannel again = ServerSocketChannel.open()) {
            again.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            again.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            assertThat(again.isOpen()).isTrue();
        }
        assertThat(((InetSocketAddress) listener.localAddress()).getPort()).isEqualTo(port);
    }

    @Test
    void closeIsIdempotentAndEveryClosedViewCompletes() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());

        listener.close();
        listener.close();
        AppFixture.get(listener.closed());
        listener.close();

        assertThat(listener.closed().isSuccess()).isTrue();
    }

    @Test
    void closedViewCannotBeForgedOrCancelledByTheApp() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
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
    void closedCompletesEvenWhenTheAppExecutorRejectsEverything() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final Listener listener =
                listen(acceptingServer(fixture).handler(r -> {}).build());
        fixture.executor.rejecting = true;

        listener.close();

        AppFixture.get(listener.closed());
    }

    @Test
    void registeredActiveConnectionsSurviveListenerCloseAndClosedDoesNotWaitForThem() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final Listener listener = listen(acceptingServer(server)
                .handler(request -> request.respond(Status.OK, bytes("still")))
                .build());
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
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
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        assertThat(authStarted.await(15, TimeUnit.SECONDS)).isTrue();

        listener.close();
        AppFixture.get(listener.closed());
        assertThat(connecting.isDone()).isFalse();
        finishAuth.complete(null);

        final NettyStrandConnection connection = connecting.get(15, TimeUnit.SECONDS);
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
        final NettyStrandClient client = clientFixture.clientBuilder().build();

        assertThatThrownBy(() -> AppFixture.get(client.connect(AppFixture.loopback(listener))))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
    }

    @Test
    void anAcceptedChannelThatRacesTheCloseIsCleanedUpAndNeverRegistered() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final NettyStrandServer.Acceptor acceptor = server.new Acceptor();
        final EmbeddedChannel listening = new EmbeddedChannel(acceptor);
        closeables.add(listening::finishAndReleaseAll);
        final ChannelHandlerContext context = listening.pipeline().context(acceptor);
        assertThat(listening.close().isSuccess()).isTrue();
        final SocketChannel socket = SocketChannel.open();
        closeables.add(socket);

        acceptor.channelRead(context, new StrandChannel(listening, socket));

        assertThat(socket.isOpen()).isFalse();
        assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater()).isZero();
    }

    @Test
    void aListenerThatWasNeverRegisteredIsClosedAtOnceAndKeepsOneCompletion() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final StrandServerChannel channel = new StrandServerChannel();
        final Listener listener = new Listener(channel, fixture.group.next());

        assertThat(listener.closed().isDone()).isFalse();
        listener.close();
        listener.close();

        assertThat(listener.closed().isSuccess()).isTrue();
        assertThat(channel.isOpen()).isFalse();
    }
}
