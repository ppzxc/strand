package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelException;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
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

    @Test
    void aChannelOpenedWhileShutdownWinsIsClosed() throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandClient> owner = new CompletableFuture<>();
        final CompletableFuture<Future<@Nullable Void>> stopped = new CompletableFuture<>();
        final StrandChannel channel = new StrandChannel();
        final NettyStrandClient client = fixture.clientBuilder()
                .channels(() -> {
                    stopped.complete(owner.join().shutdown());
                    return channel;
                })
                .build();
        owner.complete(client);

        final NettyConnectAttempt attempt =
                client.connectAttempt(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9));

        softly.assertThat(NettyConnectAttemptSupport.failureOf(attempt).cause())
                .isInstanceOf(IllegalStateException.class);
        softly.assertThat(channel.isOpen()).isFalse();
        softly.assertThat(stopped.join().await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void aFallbackAddressWhoseChannelCannotBeOpenedFailsTheAttempt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final ChannelException noDescriptors = new ChannelException("Too many open files");
        final Iterator<ConnectionParams.ChannelSource> sources = Arrays.<ConnectionParams.ChannelSource>asList(
                        StrandChannel::new, () -> FailingCallbacks.failWith(noDescriptors))
                .iterator();
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> new InetAddress[] {
                    NettyConnectAttemptSupport.loopback(1), NettyConnectAttemptSupport.loopback(2)
                })
                .channels(() -> sources.next().open())
                .build();

        final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(
                client.connectAttempt(InetSocketAddress.createUnresolved("two-addresses", closedPort())));

        assertThat(failure.cause()).isSameAs(noDescriptors);
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}
