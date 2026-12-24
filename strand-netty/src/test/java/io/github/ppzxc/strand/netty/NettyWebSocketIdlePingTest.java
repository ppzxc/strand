package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyWebSocketIdlePingTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void webSocketPingsDoNotReplaceTheIdleStrandPing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(
                closeables,
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> PreparedHandler.of(request -> request.respond(Status.OK, request.payload())),
                Duration.ofMillis(300),
                null);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);
        final int framesBefore = peer.frames().binaryMessages().size();

        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(900);
        while (System.nanoTime() < until) {
            NettyWebSocketCloseSupport.pingEmpty(peer);
            Thread.sleep(40);
        }

        softly.assertThat(peer.frames().binaryMessages().size()).isGreaterThan(framesBefore);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }
}
