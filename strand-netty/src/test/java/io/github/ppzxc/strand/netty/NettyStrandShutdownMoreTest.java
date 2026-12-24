package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.netty.util.concurrent.Future;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandShutdownMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void connectionsWithPendingWorkAreAbortedWhenTheGraceExpires()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofMillis(300), Duration.ofSeconds(30))
                .handlerFactory(c -> {
                    serverSide.complete(c);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection client = AppSupport.connect(
                closeables, clientFixture.clientBuilder().handler(r -> {}).build(), listener);
        final NettyStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle pending = accepted.request(Request.of(TYPE, AppSupport.bytes("never answered")));
        final long start = System.nanoTime();

        AppFixture.get(server.shutdown());

        softly.assertThat(System.nanoTime() - start)
                .isGreaterThanOrEqualTo(Duration.ofMillis(300).toNanos());
        final RequestResult outcome = serverFixture.result(pending.result());
        softly.assertThat(outcome.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(outcome.certainty()).isNotEqualTo(Certainty.RESPONSE);
        softly.assertThat(serverFixture.result(accepted.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertThat(client).isNotNull();
        softly.assertAll();
    }

    @Test
    void repeatedShutdownReturnsTheSameOutcomeAndNeverExtendsTheDeadline()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final Duration deadline = Duration.ofSeconds(2);
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofMillis(100), deadline)
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        AppFixtureResults.requestWhenServed(
                clientFixture,
                connection,
                Request.of(TYPE, AppSupport.bytes(NettyStrandShutdownSupport.HELD_PAYLOAD)),
                true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();

        final long first = System.nanoTime();
        final Future<@Nullable Void> stopped = server.shutdown();
        Thread.sleep(deadline.toMillis() * 3 / 4);
        softly.assertThat(server.shutdown()).isSameAs(stopped);
        AppSupport.awaitTrue(() -> server.shutdownResult().isDone());
        final long elapsed = System.nanoTime() - first;

        softly.assertThat(elapsed).isGreaterThanOrEqualTo(deadline.toNanos());
        softly.assertThat(elapsed).isLessThan(deadline.toNanos() * 7 / 4);
        final ShutdownResult result = server.shutdownResult().resultNow();
        softly.assertThat(result.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        softly.assertThatThrownBy(() -> AppFixture.get(stopped))
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        softly.assertThat(server.shutdownResult().resultNow()).isSameAs(result);
        releaseHandler.complete(null);
        AppFixture.get(server.resourcesTerminated());
        softly.assertAll();
    }

    @Test
    void aMissedDeadlineIsKeptWithTheRemainingResourcesAndNeverTurnsIntoSuccess()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        AppFixtureResults.requestWhenServed(
                clientFixture,
                connection,
                Request.of(TYPE, AppSupport.bytes(NettyStrandShutdownSupport.HELD_PAYLOAD)),
                true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();

        final Future<@Nullable Void> stopped = server.shutdown();

        softly.assertThatThrownBy(() -> AppFixture.get(stopped))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        final ShutdownResult result = server.shutdownResult().resultNow();
        softly.assertThat(result.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        softly.assertThat(result.remainingResources()).containsEntry(Resource.HANDLER_TASKS, 1L);
        softly.assertThat(stopped.cause())
                .isInstanceOf(ShutdownDeadlineExceededException.class)
                .extracting(cause -> ((ShutdownDeadlineExceededException) cause).remainingResources())
                .isEqualTo(result.remainingResources());
        softly.assertThat(server.resourcesTerminated().isDone()).isFalse();
        releaseHandler.complete(null);
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdownResult().resultNow()).isSameAs(result);
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        softly.assertThat(stopped.isSuccess()).isFalse();
        softly.assertAll();
    }

    @Test
    void resourcesTerminatedWaitsUntilTheAppClaimsAnUnreleasedResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger disposals = new AtomicInteger();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(r -> {}, disposals::incrementAndGet);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        clientFixture.clientBuilder().build().connectAttempt(AppSupport.loopback(listener));
        softly.assertThat(factoryEntered.await(15, TimeUnit.SECONDS)).isTrue();
        final Future<@Nullable Void> stopped = server.shutdown();
        AppSupport.awaitTrue(() -> server.shutdownResult().isDone());
        serverFixture.applicationExecutor().rejectTasks();
        releaseFactory.countDown();
        AppSupport.awaitTrue(() -> server.unreleasedHandlers().size() == 1);

        softly.assertThat(server.resourcesTerminated().isDone()).isFalse();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        softly.assertThat(server.shutdownResult().resultNow().remainingResources())
                .containsKey(Resource.FACTORY_TASKS);
        final Optional<PreparedHandler> owned =
                server.unreleasedHandlers().get(0).claim();
        softly.assertThat(owned).isPresent();

        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.resourceUsage(Resource.FACTORY_TASKS).current())
                .isZero();
        softly.assertThat(disposals).hasValue(0);
        AppSupport.awaitTrue(stopped::isDone);
        softly.assertThat(stopped.isSuccess()).isFalse();
        softly.assertAll();
    }

    @Test
    void shutdownOutcomesAreRetainedEvenWhenTheAppExecutorRejectsNotifications()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        serverFixture.applicationExecutor().rejectTasks();

        final Future<@Nullable Void> stopped = server.shutdown();

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        AppFixture.get(listener.closed());
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
    }

    @Test
    void closedDoesNotWaitForAHandlerThatNeverReturns()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {
                        handling.countDown();
                        releaseHandler.get(60, TimeUnit.SECONDS);
                    });
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection clientSide =
                AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        AppFixtureResults.requestWhenServed(
                clientFixture,
                clientSide,
                Request.of(TYPE, AppSupport.bytes(NettyStrandShutdownSupport.HELD_PAYLOAD)),
                true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();
        final NettyStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);

        serverSide.abort();
        final CloseNotice notice = serverFixture.result(serverSide.closed());

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(server.resourceUsage(Resource.HANDLER_TASKS).current())
                .isEqualTo(1);
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        releaseHandler.complete(null);
        AppSupport.awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void shutdownCountsFromTheFirstCallEvenWhenTheGraceIsZero()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = NettyStrandShutdownSupport.server(
                        serverFixture, Duration.ZERO, Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection clientSide =
                AppSupport.connect(closeables, clientFixture.clientBuilder().build(), listener);
        final NettyStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
        clientSide.request(Request.of(TYPE, AppSupport.bytes("unanswered")));

        AppFixture.get(server.shutdown());

        softly.assertThat(serverSide.closed().isDone()).isTrue();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertThat(((InetSocketAddress) listener.localAddress()).getPort())
                .isPositive();
        softly.assertAll();
    }
}
