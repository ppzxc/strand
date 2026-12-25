package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.EnumSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyTerminatedLoopTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aConnectOnATerminatedGroupFailsAndReturnsEveryReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder().build();
        fixture.loops().shutdownEventLoops();

        final NettyConnectAttempt attempt =
                client.connectAttempt(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9));

        final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(attempt);
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        softly.assertThat(AppFixture.get(attempt.transportReleased())).isNull();
        softly.assertThat(EnumSet.range(Resource.OUTGOING_REQUESTS, Resource.FACTORY_TASKS))
                .allSatisfy(resource -> softly.assertThat(
                                client.resourceUsage(resource).current())
                        .as(resource.name())
                        .isZero());
        softly.assertThat(AppFixture.get(client.shutdown())).isNull();
        softly.assertAll();
    }

    @Test
    void aListenOnATerminatedGroupFailsAndDoesNotHoldTheShutdown()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        fixture.loops().shutdownEventLoops();

        assertThatThrownBy(() -> AppFixture.get(AppSupport.completionOf(server.listen(AppSupport.anyLoopback()))))
                .hasCauseInstanceOf(RejectedExecutionException.class);
        assertThat(AppFixture.get(server.shutdown())).isNull();
    }
}
