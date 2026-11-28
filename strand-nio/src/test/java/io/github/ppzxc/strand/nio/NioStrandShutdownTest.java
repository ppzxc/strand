package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioStrandShutdownTest {

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture track(final AppFixture fixture) {
        closeables.add(fixture);
        return fixture;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void awaitTrue(final BooleanSupplier condition) throws Exception {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static boolean done(final CompletionStage<?> stage) {
        return stage.toCompletableFuture().isDone();
    }

    private NioStrandServer.Builder server(final AppFixture fixture, final Duration grace, final Duration deadline) {
        return fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .shutdownGrace(grace)
                .shutdownDeadline(deadline);
    }

    private Listener listen(final NioStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private NioStrandConnection connect(final NioStrandClient client, final Listener listener) throws Exception {
        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.add(connection::abort);
        return connection;
    }

    private static final class SkewClock implements java.util.function.LongSupplier {
        private final AtomicLong skew = new AtomicLong();

        @Override
        public long getAsLong() {
            return System.nanoTime() + skew.get();
        }

        void advance(final Duration duration) {
            skew.addAndGet(duration.toNanos());
        }
    }

    @Test
    void shutdownStopsIntakeClosesListenersAndConnectionsAndCompletesOnlyAfterTheRealCleanup() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(5), Duration.ofSeconds(10))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, bytes("ok")));
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        final NioStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
        assertThat(server.shutdownResult().isDone()).isFalse();
        assertThat(done(server.resourcesTerminated())).isFalse();

        final CompletionStage<Void> stopped = server.shutdown();
        AppFixture.get(stopped);

        AppFixture.get(listener.closed());
        assertThat(done(listener.closed())).isTrue();
        final CloseNotice notice = serverFixture.result(serverSide.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).hasValue(CloseNotice.Sender.LOCAL);
        assertThat(clientFixture.result(clientSide.closed()).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(server.shutdownResult().isDone()).isTrue();
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        assertThat(server.shutdownResult().resultNow().remainingResources()).isEmpty();
        AppFixture.get(server.resourcesTerminated());
        assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();

        assertThat(serverFixture.pool.isShutdown()).isFalse();
    }

    @Test
    void afterShutdownNoNewListenerOrConnectionIsAccepted() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        AppFixture.get(server.shutdown());
        AppFixture.get(client.shutdown());

        assertThatThrownBy(() -> AppFixture.get(server.listen(AppFixture.anyLoopback())))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        final NioConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater()).isZero();
    }

    @Test
    void clientShutdownCancelsInFlightAttemptsAndClosesEstablishedConnections() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch authEntered = new CountDownLatch(1);
        final CompletableFuture<Void> releaseAuth = new CompletableFuture<>();
        final NioStrandServer server = serverFixture
                .serverBuilder()
                .authenticate(c -> {
                    authEntered.countDown();
                    releaseAuth.get(60, TimeUnit.SECONDS);
                    return AuthenticationResult.accepted("p");
                })
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final NioConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        assertThat(authEntered.await(15, TimeUnit.SECONDS)).isTrue();

        AppFixture.get(client.shutdown());
        releaseAuth.complete(null);

        assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        AppFixture.get(client.resourcesTerminated());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
    }

    @Test
    void connectionsWithPendingWorkAreAbortedWhenTheGraceExpires() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofMillis(300), Duration.ofSeconds(30))
                .handlerFactory(c -> {
                    serverSide.complete(c);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection client =
                connect(clientFixture.clientBuilder().handler(r -> {}).build(), listener);

        final NioStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
        final RequestHandle pending = accepted.request(Request.of(TYPE, bytes("never answered")));
        final long start = System.nanoTime();

        AppFixture.get(server.shutdown());

        assertThat(System.nanoTime() - start)
                .isGreaterThanOrEqualTo(Duration.ofMillis(300).toNanos());
        final RequestResult outcome = serverFixture.result(pending.result());
        assertThat(outcome.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(outcome.certainty()).isNotEqualTo(Certainty.RESPONSE);
        assertThat(serverFixture.result(accepted.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        assertThat(client).isNotNull();
    }

    @Test
    void repeatedShutdownReturnsTheSameOutcomeAndNeverExtendsTheDeadline() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final SkewClock clock = new SkewClock();
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<Void> releaseHandler = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(3))
                .nanoClock(clock)
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("hold")), true);
        assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();

        final CompletionStage<Void> first = server.shutdown();
        clock.advance(Duration.ofSeconds(2));
        final CompletionStage<Void> second = server.shutdown();
        assertThat(server.shutdownResult().isDone()).isFalse();

        clock.advance(Duration.ofMillis(1500));
        server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());

        final ShutdownResult result = server.shutdownResult().resultNow();
        assertThat(result.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        awaitTrue(() -> done(first) && done(second));
        assertThat(first.toCompletableFuture()).isCompletedExceptionally();
        assertThat(second.toCompletableFuture()).isCompletedExceptionally();
        assertThat(server.shutdownResult().resultNow()).isSameAs(result);
        releaseHandler.complete(null);
        AppFixture.get(server.resourcesTerminated());
    }

    @Test
    void aMissedDeadlineIsKeptWithTheRemainingResourcesAndNeverTurnsIntoSuccess() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<Void> releaseHandler = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("hold")), true);
        assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();

        final CompletionStage<Void> stopped = server.shutdown();

        assertThatThrownBy(() -> AppFixture.get(stopped))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        final ShutdownResult result = server.shutdownResult().resultNow();
        assertThat(result.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        assertThat(result.remainingResources()).containsEntry(Resource.HANDLER_TASKS, 1L);
        final Throwable cause;
        try {
            AppFixture.get(stopped);
            throw new AssertionError("기한 초과여야 한다");
        } catch (ExecutionException e) {
            cause = e.getCause();
        }
        assertThat(((ShutdownDeadlineExceededException) cause).remainingResources())
                .isEqualTo(result.remainingResources());

        assertThat(done(server.resourcesTerminated())).isFalse();
        releaseHandler.complete(null);
        AppFixture.get(server.resourcesTerminated());
        assertThat(server.shutdownResult().resultNow()).isSameAs(result);
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        assertThat(stopped.toCompletableFuture()).isCompletedExceptionally();
    }

    @Test
    void resourcesTerminatedWaitsUntilTheAppClaimsAnUnreleasedResult() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        final AtomicInteger disposals = new AtomicInteger();
        final NioStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(500))
                .handlerFactory(connection -> {
                    factoryEntered.countDown();
                    releaseFactory.await();
                    return PreparedHandler.of(r -> {}, disposals::incrementAndGet);
                })
                .build();
        final Listener listener = listen(server);
        clientFixture.clientBuilder().build().connectAttempt(AppFixture.loopback(listener));
        assertThat(factoryEntered.await(15, TimeUnit.SECONDS)).isTrue();
        final CompletionStage<Void> stopped = server.shutdown();
        awaitTrue(() -> server.shutdownResult().isDone());
        serverFixture.executor.rejecting = true;
        releaseFactory.countDown();
        awaitTrue(() -> server.unreleasedHandlers().size() == 1);

        assertThat(done(server.resourcesTerminated())).isFalse();
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        final Optional<PreparedHandler> owned =
                server.unreleasedHandlers().get(0).claim();
        assertThat(owned).isPresent();

        AppFixture.get(server.resourcesTerminated());
        assertThat(server.resourceUsage(Resource.FACTORY_TASKS).current()).isZero();
        assertThat(disposals).hasValue(0);
        awaitTrue(() -> done(stopped));
        assertThat(stopped.toCompletableFuture()).isCompletedExceptionally();
    }

    @Test
    void shutdownOutcomesAreRetainedEvenWhenTheAppExecutorRejectsNotifications() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        serverFixture.executor.rejecting = true;

        final CompletionStage<Void> stopped = server.shutdown();

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        AppFixture.get(listener.closed());
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
    }

    @Test
    void anExecutorThatAcceptsButNeverRunsTasksStillLetsEveryShutdownStageFinishAfterTheDeadline() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final NioStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(300))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .shutdownGrace(Duration.ofMillis(100))
                .shutdownDeadline(Duration.ofMillis(300))
                .build();
        final NioConnectAttempt attempt = client.connectAttempt(new InetSocketAddress("127.0.0.1", 1));
        serverFixture.executor.swallowing = true;
        clientFixture.executor.swallowing = true;

        final CompletionStage<Void> stopped = server.shutdown();

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        AppFixture.get(listener.closed());
        AppFixture.get(client.shutdown());
        AppFixture.get(attempt.transportReleased());
    }

    @Test
    void aBlockedListenerShutdownCallbackDoesNotDelayAnotherListenersNotification() throws Exception {
        final AppFixture firstFixture = track(AppFixture.plain());
        final AppFixture secondFixture = track(AppFixture.plain());
        final NioStrandServer firstServer = server(firstFixture, Duration.ofMillis(50), Duration.ofMillis(100))
                .handler(r -> {})
                .build();
        final NioStrandServer secondServer = server(secondFixture, Duration.ofMillis(50), Duration.ofMillis(100))
                .handler(r -> {})
                .build();
        final Listener firstListener = listen(firstServer);
        final Listener secondListener = listen(secondServer);
        final CountDownLatch firstCallbackStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstCallback = new CountDownLatch(1);
        final CountDownLatch secondCallbackCompleted = new CountDownLatch(1);
        firstListener.closed().thenRun(() -> {
            firstCallbackStarted.countDown();
            try {
                releaseFirstCallback.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        secondListener.closed().thenRun(secondCallbackCompleted::countDown);
        firstFixture.executor.swallowing = true;
        secondFixture.executor.swallowing = true;

        firstServer.shutdown();
        try {
            assertThat(firstCallbackStarted.await(5, TimeUnit.SECONDS)).isTrue();
            secondServer.shutdown();
            assertThat(secondCallbackCompleted.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseFirstCallback.countDown();
        }
    }

    @Test
    void shutdownStagesCompleteOnTheAppExecutorWhenItRunsTasks() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NioStrandServer server = server(fixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final List<String> threads = new CopyOnWriteArrayList<>();

        server.resourcesTerminated()
                .thenRun(() -> threads.add(Thread.currentThread().getName()));
        listener.closed().thenRun(() -> threads.add(Thread.currentThread().getName()));

        server.shutdown();
        awaitTrue(() -> threads.size() == 2);
        assertThat(threads).allMatch(name -> name.startsWith("app-executor-"));
    }

    @Test
    void resourcesTerminatedDoesNotWaitForABlockingShutdownCallback() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final ExecutorService appExecutor = Executors.newSingleThreadExecutor();
        closeables.add(() -> appExecutor.shutdownNow());
        final NioStrandServer server = fixture.serverBuilder()
                .executor(appExecutor)
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(r -> {})
                .shutdownGrace(Duration.ofMillis(100))
                .shutdownDeadline(Duration.ofMillis(300))
                .build();
        listen(server);
        final CountDownLatch callbackEntered = new CountDownLatch(1);
        final CountDownLatch callbackFinished = new CountDownLatch(1);
        final CountDownLatch releaseCallback = new CountDownLatch(1);
        final CountDownLatch executorHeld = new CountDownLatch(1);
        final CountDownLatch executorFinished = new CountDownLatch(1);
        final CountDownLatch releaseExecutor = new CountDownLatch(1);
        final AtomicBoolean executorWaitTimedOut = new AtomicBoolean();
        final AtomicBoolean callbackWaitTimedOut = new AtomicBoolean();
        appExecutor.execute(() -> {
            executorHeld.countDown();
            try {
                executorWaitTimedOut.set(!releaseExecutor.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                executorFinished.countDown();
            }
        });
        assertThat(executorHeld.await(5, TimeUnit.SECONDS)).isTrue();
        server.shutdown().thenRun(() -> {
            callbackEntered.countDown();
            try {
                callbackWaitTimedOut.set(!releaseCallback.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                callbackFinished.countDown();
            }
        });

        try {
            releaseExecutor.countDown();
            assertThat(callbackEntered.await(5, TimeUnit.SECONDS)).isTrue();
            server.resourcesTerminated().toCompletableFuture().get(5, TimeUnit.SECONDS);
        } finally {
            releaseExecutor.countDown();
            releaseCallback.countDown();
        }
        assertThat(executorFinished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(callbackFinished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(executorWaitTimedOut.get()).isFalse();
        assertThat(callbackWaitTimedOut.get()).isFalse();
    }

    @Test
    void theServerShutdownStageCompletesOnTheAppExecutorWhenItRunsTasks() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofMillis(300), Duration.ofSeconds(30))
                .handlerFactory(c -> {
                    serverSide.complete(c);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        connect(clientFixture.clientBuilder().handler(r -> {}).build(), listener);

        serverSide.get(15, TimeUnit.SECONDS).request(Request.of(TYPE, bytes("never answered")));
        final List<String> threads = new CopyOnWriteArrayList<>();

        final CompletionStage<Void> stopped = server.shutdown();
        assertThat(done(stopped)).isFalse();
        stopped.thenRun(() -> threads.add(Thread.currentThread().getName()));

        AppFixture.get(stopped);
        awaitTrue(() -> threads.size() == 1);
        assertThat(threads).allMatch(name -> name.startsWith("app-executor-"));
    }

    @Test
    void theClientShutdownStageCompletesOnTheAppExecutorWhenItRunsTasks() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<NioStrandConnection> serverSide = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(30))
                .handlerFactory(c -> {
                    serverSide.complete(c);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .shutdownGrace(Duration.ofMillis(300))
                .shutdownDeadline(Duration.ofSeconds(30))
                .handler(r -> {})
                .build();
        final NioStrandConnection connection = connect(client, listener);
        connection.request(Request.of(TYPE, bytes("never answered")));
        final List<String> threads = new CopyOnWriteArrayList<>();

        final CompletionStage<Void> stopped = client.shutdown();
        assertThat(done(stopped)).isFalse();
        stopped.thenRun(() -> threads.add(Thread.currentThread().getName()));

        AppFixture.get(stopped);
        awaitTrue(() -> threads.size() == 1);
        assertThat(threads).allMatch(name -> name.startsWith("app-executor-"));
    }

    @Test
    void transportReleasedCompletesOnTheAppExecutorWhenItRunsTasks() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final List<String> threads = new CopyOnWriteArrayList<>();

        final NioConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        attempt.transportReleased()
                .thenRun(() -> threads.add(Thread.currentThread().getName()));

        AppFixture.get(attempt.transportReleased());
        awaitTrue(() -> threads.size() == 1);
        assertThat(threads).allMatch(name -> name.startsWith("app-executor-"));
    }

    @Test
    void closedDoesNotWaitForAHandlerThatNeverReturns() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<Void> releaseHandler = new CompletableFuture<>();
        final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {
                        handling.countDown();
                        releaseHandler.get(60, TimeUnit.SECONDS);
                    });
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(clientSide, Request.of(TYPE, bytes("hold")), true);
        assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();
        final NioStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);

        serverSide.abort();
        final CloseNotice notice = serverFixture.result(serverSide.closed());

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(server.resourceUsage(Resource.HANDLER_TASKS).current()).isEqualTo(1);
        assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        releaseHandler.complete(null);
        awaitTrue(() -> server.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
    }

    @Test
    void racingCloseAndAbortFromManyThreadsKeepOneRetainedClosedResultAndReleaseEverythingOnce() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> r.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(server);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final List<NioStrandConnection> connections = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            connections.add(connect(client, listener));
        }
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        for (final NioStrandConnection connection : connections) {
            for (int i = 0; i < 4; i++) {
                final int variant = i;
                final Thread thread = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (variant % 2 == 0) {
                        connection.close();
                    } else {
                        connection.abort();
                    }
                    connection.close();
                    connection.abort();
                });
                thread.start();
                threads.add(thread);
            }
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }

        for (final NioStrandConnection connection : connections) {
            final CloseNotice notice = clientFixture.result(connection.closed());
            assertThat(clientFixture.result(connection.closed())).isSameAs(notice);
        }
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        AppFixture.get(server.shutdown());
        assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
    }

    @Test
    void shutdownCountsFromTheFirstCallEvenWhenTheGraceIsZero() throws Exception {
        final AppFixture serverFixture = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
        final NioStrandServer server = server(serverFixture, Duration.ZERO, Duration.ofSeconds(5))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NioStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        final NioStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
        clientSide.request(Request.of(TYPE, bytes("unanswered")));

        AppFixture.get(server.shutdown());

        assertThat(serverSide.closed().isDone()).isTrue();
        assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        assertThat(((InetSocketAddress) listener.localAddress()).getPort()).isPositive();
    }
}
