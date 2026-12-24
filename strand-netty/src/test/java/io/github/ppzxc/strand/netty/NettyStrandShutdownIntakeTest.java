package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandShutdownIntakeTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void afterShutdownNoNewListenerOrConnectionIsAccepted()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        AppFixture.get(server.shutdown());
        AppFixture.get(client.shutdown());

        softly.assertThatThrownBy(() -> AppFixture.get(server.listen(AppSupport.anyLoopback())))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        final NettyConnectAttempt attempt = client.connectAttempt(AppSupport.loopback(listener));
        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aChannelAcceptedAfterShutdownStartedIsClosedWithoutKeepingAnyReservation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final NettyStrandServer.Admission.Acceptor acceptor =
                server.new Admission(new InetSocketAddress(0), Transport.tcp()).new Acceptor();
        final EmbeddedChannel listening = new EmbeddedChannel(acceptor);
        closeables.track(listening::finishAndReleaseAll);
        final ChannelHandlerContext context = listening.pipeline().context(acceptor);
        final ServerSocketChannel bound = closeables.track(ServerSocketChannel.open());
        bound.bind(AppSupport.anyLoopback());
        final SocketChannel peer = closeables.track(SocketChannel.open(bound.getLocalAddress()));
        final SocketChannel accepted = closeables.track(bound.accept());
        AppFixture.get(server.shutdown());

        acceptor.channelRead(context, new StrandChannel(listening, accepted));

        softly.assertThat(accepted.isOpen()).isFalse();
        softly.assertThat(peer.read(ByteBuffer.allocate(1))).isEqualTo(-1);
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(server.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aListenAlreadyInFlightWhenShutdownStartsIsClosedAndShutdownWaitsForIt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final CountDownLatch release = new CountDownLatch(1);
        serverFixture.loops().blockEventLoops(release);
        final Future<Listener> listening = server.listen(AppSupport.anyLoopback());

        final Future<@Nullable Void> stopped = server.shutdown();
        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        release.countDown();

        softly.assertThatThrownBy(() -> AppFixture.get(listening)).isInstanceOf(ExecutionException.class);
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }
}
