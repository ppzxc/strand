package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.util.concurrent.Future;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandShutdownRaceTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void racingCloseAndAbortFromManyThreadsKeepOneRetainedClosedResultAndReleaseEverythingOnce()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> r.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final List<NettyStrandConnection> connections = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            connections.add(AppSupport.connect(closeables, client, listener));
        }
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        for (final NettyStrandConnection connection : connections) {
            for (int i = 0; i < 4; i++) {
                threads.add(NettyStrandShutdownSupport.racer(connection, i, start));
            }
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }

        for (final NettyStrandConnection connection : connections) {
            final CloseNotice notice = clientFixture.result(connection.closed());
            softly.assertThat(clientFixture.result(connection.closed())).isSameAs(notice);
        }
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        AppFixture.get(server.shutdown());
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }

    @Test
    void concurrentFirstShutdownCallsStartOneShutdownAndShareTheResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> r.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<@Nullable Void>> futures = new CopyOnWriteArrayList<>();
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            threads.add(NettyStrandShutdownSupport.shutdownCaller(server, start, futures));
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }

        softly.assertThat(futures).hasSize(6);
        softly.assertThat(futures)
                .allSatisfy(future -> softly.assertThat(future).isSameAs(futures.get(0)));
        AppFixture.get(futures.get(0));
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }
}
