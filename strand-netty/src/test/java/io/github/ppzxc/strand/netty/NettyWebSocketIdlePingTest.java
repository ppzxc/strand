package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyWebSocketIdlePingTest extends NettyWebSocketCloseWork3 {
    @Test
    void webSocketPingsDoNotReplaceTheIdleStrandPing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer(
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> PreparedHandler.of(request -> request.respond(Status.OK, request.payload())),
                Duration.ofMillis(300),
                null);
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final int framesBefore = peer.binaryMessages().size();

        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(900);
        while (System.nanoTime() < until) {
            pingEmpty(peer);
            Thread.sleep(40);
        }

        softly.assertThat(peer.binaryMessages().size()).isGreaterThan(framesBefore);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }
}
