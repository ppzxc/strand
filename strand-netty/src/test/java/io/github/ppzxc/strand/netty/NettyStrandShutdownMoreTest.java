package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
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
import io.netty.util.concurrent.Future;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyStrandShutdownMoreTest extends NettyStrandShutdownWork2 {
    @Test
    void connectionsWithPendingWorkAreAbortedWhenTheGraceExpires()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer server = server(serverFixture, Duration.ofMillis(300), Duration.ofSeconds(30))
                .handlerFactory(c -> {
                    serverSide.complete(c);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection client =
                connect(clientFixture.clientBuilder().handler(r -> {}).build(), listener);
        final NettyStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle pending = accepted.request(Request.of(TYPE, bytes("never answered")));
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
        final NettyStrandServer server = server(serverFixture, Duration.ofMillis(100), deadline)
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes(HELD_PAYLOAD)), true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();

        final long first = System.nanoTime();
        final Future<@Nullable Void> stopped = server.shutdown();
        Thread.sleep(deadline.toMillis() * 3 / 4);
        softly.assertThat(server.shutdown()).isSameAs(stopped);
        awaitTrue(() -> server.shutdownResult().isDone());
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
        final NettyStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes(HELD_PAYLOAD)), true);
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
        final NettyStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(r -> {}, disposals::incrementAndGet);
                })
                .build();
        final Listener listener = listen(server);
        clientFixture.clientBuilder().build().connectAttempt(AppFixture.loopback(listener));
        softly.assertThat(factoryEntered.await(15, TimeUnit.SECONDS)).isTrue();
        final Future<@Nullable Void> stopped = server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());
        serverFixture.rejectExecutorTasks();
        releaseFactory.countDown();
        awaitTrue(() -> server.unreleasedHandlers().size() == 1);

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
        awaitTrue(stopped::isDone);
        softly.assertThat(stopped.isSuccess()).isFalse();
        softly.assertAll();
    }

    @Test
    void shutdownOutcomesAreRetainedEvenWhenTheAppExecutorRejectsNotifications()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        serverFixture.rejectExecutorTasks();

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
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {
                        handling.countDown();
                        releaseHandler.get(60, TimeUnit.SECONDS);
                    });
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(clientSide, Request.of(TYPE, bytes(HELD_PAYLOAD)), true);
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
        awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void racingCloseAndAbortFromManyThreadsKeepOneRetainedClosedResultAndReleaseEverythingOnce()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> r.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final List<NettyStrandConnection> connections = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            connections.add(connect(client, listener));
        }
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        for (final NettyStrandConnection connection : connections) {
            for (int i = 0; i < 4; i++) {
                threads.add(racer(connection, i, start));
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
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> r.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(server);
        connect(clientFixture.clientBuilder().build(), listener);
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<@Nullable Void>> futures = new CopyOnWriteArrayList<>();
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            threads.add(shutdownCaller(server, start, futures));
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

    @Test
    void shutdownCountsFromTheFirstCallEvenWhenTheGraceIsZero()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = server(serverFixture, Duration.ZERO, Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        final NettyStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
        clientSide.request(Request.of(TYPE, bytes("unanswered")));

        AppFixture.get(server.shutdown());

        softly.assertThat(serverSide.closed().isDone()).isTrue();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertThat(((InetSocketAddress) listener.localAddress()).getPort())
                .isPositive();
        softly.assertAll();
    }
}
