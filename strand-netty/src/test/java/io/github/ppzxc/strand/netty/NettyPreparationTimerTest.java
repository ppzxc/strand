package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NettyPreparationTimerTest {
    private static final Duration LONG_PREPARATION = Duration.ofMinutes(10);

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.plain());
    final RecordingLoopGroup serverLoops = new RecordingLoopGroup();
    final RecordingLoopGroup clientLoops = new RecordingLoopGroup();

    @BeforeEach
    void trackGroups() {
        closeables.track(() -> NettyStartFailureSupport.shutdown(serverLoops));
        closeables.track(() -> NettyStartFailureSupport.shutdown(clientLoops));
    }

    @Test
    void aClosedConnectionLeavesNoTimerOnEitherSide()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture)
                        .eventLoopGroup(serverLoops)
                        .preparationDeadline(LONG_PREPARATION)
                        .handler(request -> {})
                        .build());

        final NettyStrandConnection connection = AppSupport.connect(closeables, client(), listener);
        connection.close();
        fixture.result(connection.closed());

        AppSupport.awaitTrue(clientLoops::nothingLeftScheduled);
        AppSupport.awaitTrue(serverLoops::nothingLeftScheduled);
        softly.assertThat(clientLoops.scheduledCount()).isPositive();
        softly.assertThat(serverLoops.scheduledCount()).isPositive();
        softly.assertAll();
    }

    @Test
    void anAttemptThatNeverConnectedLeavesNoTimer()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyConnectAttempt attempt = client().connectAttempt(refusingAddress());

        softly.assertThat(attempt.transportReleased().await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        softly.assertThat(attempt.result().cause()).isInstanceOf(PreparationFailedException.class);
        AppSupport.awaitTrue(clientLoops::nothingLeftScheduled);
        softly.assertThat(clientLoops.scheduledCount()).isPositive();
        softly.assertAll();
    }

    private NettyStrandClient client() {
        return fixture.clientBuilder()
                .eventLoopGroup(clientLoops)
                .preparationDeadline(LONG_PREPARATION)
                .build();
    }

    private static InetSocketAddress refusingAddress() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), socket.getLocalPort());
        }
    }
}
