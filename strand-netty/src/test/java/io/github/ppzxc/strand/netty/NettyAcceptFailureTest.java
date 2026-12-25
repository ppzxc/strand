package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyAcceptFailureTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aFailedAcceptStopsReadingForOneSecond() {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = failedAccept();

        softly.assertThat(listening.config().isAutoRead()).isFalse();
        advance(listening, 999);
        softly.assertThat(listening.config().isAutoRead()).isFalse();
        advance(listening, 1);
        softly.assertThat(listening.config().isAutoRead()).isTrue();
        softly.assertAll();
    }

    @Test
    void aListenerClosedDuringThePauseStaysPaused() {
        final SoftAssertions softly = new SoftAssertions();
        final EmbeddedChannel listening = failedAccept();

        softly.assertThat(listening.close().isSuccess()).isTrue();
        advance(listening, 1000);

        softly.assertThat(listening.config().isAutoRead()).isFalse();
        softly.assertAll();
    }

    private EmbeddedChannel failedAccept() {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final EmbeddedChannel listening =
                new EmbeddedChannel(server.new Admission(new InetSocketAddress(0), Transport.tcp()).new Acceptor());
        closeables.track(listening::finishAndReleaseAll);
        listening.freezeTime();
        listening.pipeline().fireExceptionCaught(new IOException("Too many open files"));
        return listening;
    }

    private static void advance(final EmbeddedChannel listening, final long milliseconds) {
        listening.advanceTimeBy(milliseconds, TimeUnit.MILLISECONDS);
        listening.runPendingTasks();
    }
}
