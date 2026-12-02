package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownKind;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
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
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NioShutdownExecutorTest extends NioShutdownFixture {
    @Test
    void resourcesTerminatedWaitsUntilTheAppClaimsAnUnreleasedResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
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
                    clientFixture.clientBuilder().build().connectAttempt(AppFixtureSupport.loopback(listener));
                    if (!factoryEntered.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("factoryEntered did not reach its gate");
                    }
                    final CompletionStage<@Nullable Void> stopped = server.shutdown();
                    awaitTrue(() -> server.shutdownResult().isDone());
                    serverFixture.execution().rejectAll();
                    releaseFactory.countDown();
                    awaitTrue(() -> server.unreleasedHandlers().size() == 1);

                    assertThat(done(server.resourcesTerminated())).isFalse();
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
                    final Optional<PreparedHandler> owned =
                            server.unreleasedHandlers().get(0).claim();
                    assertThat(owned).isPresent();

                    AppFixtureSupport.get(server.resourcesTerminated());
                    assertThat(server.resourceUsage(Resource.FACTORY_TASKS).current())
                            .isZero();
                    assertThat(disposals).hasValue(0);
                    awaitTrue(() -> done(stopped));
                    assertThat(stopped.toCompletableFuture()).isCompletedExceptionally();
                }
            }
        });
    }

    @Test
    void shutdownOutcomesAreRetainedEvenWhenTheAppExecutorRejectsNotifications()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
            final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            serverFixture.execution().rejectAll();

            final CompletionStage<@Nullable Void> stopped = server.shutdown();

            AppFixtureSupport.get(stopped);
            AppFixtureSupport.get(server.resourcesTerminated());
            AppFixtureSupport.get(listener.closed());
            assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        }
    }

    @Test
    void anExecutorThatAcceptsButNeverRunsTasksStillLetsEveryShutdownStageFinishAfterTheDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
            final NioStrandServer server = server(serverFixture, Duration.ofMillis(100), Duration.ofMillis(300))
                    .handler(r -> {})
                    .build();
            final Listener listener = listen(server);
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final NioStrandClient client = clientFixture
                        .clientBuilder()
                        .shutdownGrace(Duration.ofMillis(100))
                        .shutdownDeadline(Duration.ofMillis(300))
                        .build();
                final NioConnectAttempt attempt =
                        client.connectAttempt(new InetSocketAddress(InetAddress.getLoopbackAddress(), 1));
                serverFixture.execution().swallowAll();
                clientFixture.execution().swallowAll();

                final CompletionStage<@Nullable Void> stopped = server.shutdown();

                AppFixtureSupport.get(stopped);
                AppFixtureSupport.get(server.resourcesTerminated());
                AppFixtureSupport.get(listener.closed());
                AppFixtureSupport.get(client.shutdown());
                AppFixtureSupport.get(attempt.transportReleased());
                assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
            }
        }
    }

    @Test
    void aBlockedListenerShutdownCallbackDoesNotDelayAnotherListenersNotification()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture firstFixture = AppFixtureFactory.plain()) {
                try (final AppFixture secondFixture = AppFixtureFactory.plain()) {
                    final NioStrandServer firstServer = server(
                                    firstFixture, Duration.ofMillis(50), Duration.ofMillis(100))
                            .handler(r -> {})
                            .build();
                    final NioStrandServer secondServer = server(
                                    secondFixture, Duration.ofMillis(50), Duration.ofMillis(100))
                            .handler(r -> {})
                            .build();
                    final Listener firstListener = listen(firstServer);
                    final Listener secondListener = listen(secondServer);
                    final CountDownLatch callbackEntered = new CountDownLatch(1);
                    final CountDownLatch releaseFirst = new CountDownLatch(1);
                    final CountDownLatch callbackDone = new CountDownLatch(1);
                    firstListener.closed().thenRun(() -> {
                        callbackEntered.countDown();
                        try {
                            releaseFirst.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    secondListener.closed().thenRun(callbackDone::countDown);
                    firstFixture.execution().swallowAll();
                    secondFixture.execution().swallowAll();

                    firstServer.shutdown();
                    try {
                        if (!callbackEntered.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("callbackEntered did not reach its gate");
                        }
                        secondServer.shutdown();
                        if (!callbackDone.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("callbackDone did not reach its gate");
                        }
                    } finally {
                        releaseFirst.countDown();
                    }
                }
            }
        });
    }

    @Test
    void shutdownStagesCompleteOnTheAppExecutorWhenItRunsTasks()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture fixture = AppFixtureFactory.plain()) {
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
            assertThat(threads).allMatch(name -> name.startsWith(EXECUTOR_PREFIX));
        }
    }

    @Test
    void resourcesTerminatedDoesNotWaitForABlockingShutdownCallback()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture fixture = AppFixtureFactory.plain()) {
                final ExecutorService appExecutor = Executors.newSingleThreadExecutor();
                closeables.add(appExecutor::shutdownNow);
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
                final AtomicBoolean executorTimedOut = new AtomicBoolean();
                final AtomicBoolean callbackTimedOut = new AtomicBoolean();
                appExecutor.execute(() -> {
                    executorHeld.countDown();
                    try {
                        executorTimedOut.set(!releaseExecutor.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        executorFinished.countDown();
                    }
                });
                if (!executorHeld.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("executorHeld did not reach its gate");
                }
                server.shutdown().thenRun(() -> {
                    callbackEntered.countDown();
                    try {
                        callbackTimedOut.set(!releaseCallback.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        callbackFinished.countDown();
                    }
                });

                try {
                    releaseExecutor.countDown();
                    if (!callbackEntered.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("callbackEntered did not reach its gate");
                    }
                    server.resourcesTerminated().toCompletableFuture().get(5, TimeUnit.SECONDS);
                } finally {
                    releaseExecutor.countDown();
                    releaseCallback.countDown();
                }
                if (!executorFinished.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("executorFinished did not reach its gate");
                }
                if (!callbackFinished.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("callbackFinished did not reach its gate");
                }
                assertThat(executorTimedOut.get()).isFalse();
                assertThat(callbackTimedOut.get()).isFalse();
            }
        });
    }

    @Test
    void theServerShutdownStageCompletesOnTheAppExecutorWhenItRunsTasks()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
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

                    final CompletionStage<@Nullable Void> stopped = server.shutdown();
                    assertThat(done(stopped)).isFalse();
                    stopped.thenRun(() -> threads.add(Thread.currentThread().getName()));

                    AppFixtureSupport.get(stopped);
                    awaitTrue(() -> threads.size() == 1);
                    assertThat(threads).allMatch(name -> name.startsWith(EXECUTOR_PREFIX));
                }
            }
        });
    }

    @Test
    void theClientShutdownStageCompletesOnTheAppExecutorWhenItRunsTasks()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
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

                    final CompletionStage<@Nullable Void> stopped = client.shutdown();
                    assertThat(done(stopped)).isFalse();
                    stopped.thenRun(() -> threads.add(Thread.currentThread().getName()));

                    AppFixtureSupport.get(stopped);
                    awaitTrue(() -> threads.size() == 1);
                    assertThat(threads).allMatch(name -> name.startsWith(EXECUTOR_PREFIX));
                }
            }
        });
    }

    @Test
    void transportReleasedCompletesOnTheAppExecutorWhenItRunsTasks()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
            try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                        .handler(r -> {})
                        .build();
                final Listener listener = listen(server);
                final NioStrandClient client = clientFixture.clientBuilder().build();
                final List<String> threads = new CopyOnWriteArrayList<>();

                final NioConnectAttempt attempt = client.connectAttempt(AppFixtureSupport.loopback(listener));
                attempt.transportReleased()
                        .thenRun(() -> threads.add(Thread.currentThread().getName()));

                AppFixtureSupport.get(attempt.transportReleased());
                awaitTrue(() -> threads.size() == 1);
                assertThat(threads).allMatch(name -> name.startsWith(EXECUTOR_PREFIX));
            }
        }
    }
}
