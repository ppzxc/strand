package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandClientShutdownTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void clientShutdownCancelsInFlightAttemptsAndClosesEstablishedConnections()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch authEntered = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseAuth = new CompletableFuture<>();
        final NettyStrandServer server = serverFixture
                .serverBuilder()
                .authenticate(c -> {
                    authEntered.countDown();
                    releaseAuth.get(60, TimeUnit.SECONDS);
                    return AuthenticationResult.accepted("p");
                })
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        softly.assertThat(authEntered.await(15, TimeUnit.SECONDS)).isTrue();

        AppFixture.get(client.shutdown());
        releaseAuth.complete(null);

        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        AppFixture.get(client.resourcesTerminated());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void anAttemptStillResolvingTheNameIsCancelledAndShutdownWaitsForTheResolverToReturn()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch resolving = new CountDownLatch(1);
        final CountDownLatch releaseResolver = new CountDownLatch(1);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .shutdownGrace(Duration.ofMillis(100))
                .shutdownDeadline(Duration.ofMillis(500))
                .resolver(host -> {
                    resolving.countDown();
                    NettyStrandShutdownSupport.awaitResolverRelease(releaseResolver);
                    return new InetAddress[] {InetAddress.getLoopbackAddress()};
                })
                .build();
        final NettyConnectAttempt attempt =
                client.connectAttempt(InetSocketAddress.createUnresolved("name.invalid", 9));
        softly.assertThat(resolving.await(15, TimeUnit.SECONDS)).isTrue();

        final Future<@Nullable Void> stopped = client.shutdown();

        softly.assertThatThrownBy(() -> AppFixture.get(stopped))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result())).isInstanceOf(ExecutionException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.shutdownResult().resultNow().remainingResources())
                .containsEntry(Resource.RESOLVE_TASKS, 1L)
                .doesNotContainKey(Resource.TRANSPORTS);
        softly.assertThat(client.resourcesTerminated().isDone()).isFalse();
        releaseResolver.countDown();
        AppFixture.get(client.resourcesTerminated());
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                .isZero();
        softly.assertAll();
    }
}
