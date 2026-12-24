package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.channel.ChannelException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.EnumSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyChannelOpenFailureTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aChannelThatCannotBeOpenedFailsTheAttemptAndReturnsEveryReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final ChannelException noDescriptors = new ChannelException("Too many open files");
        final NettyStrandClient client = fixture.clientBuilder()
                .channels(() -> FailingCallbacks.failWith(noDescriptors))
                .build();

        final NettyConnectAttempt attempt =
                client.connectAttempt(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9));

        final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(attempt);
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isSameAs(noDescriptors);
        softly.assertThat(attempt.transportReleased().isSuccess()).isTrue();
        softly.assertThat(EnumSet.range(Resource.OUTGOING_REQUESTS, Resource.FACTORY_TASKS))
                .allSatisfy(resource -> softly.assertThat(
                                client.resourceUsage(resource).current())
                        .as(resource.name())
                        .isZero());
        softly.assertAll();
    }
}
