package io.github.ppzxc.strand.nio;

import static io.github.ppzxc.strand.nio.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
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
class NioShutdownBehaviorTest extends NioShutdownFixture {
    @Test
    void shutdownStopsIntakeClosesListenersAndConnectionsAndCompletesOnlyAfterTheRealCleanup()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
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

                    final CompletionStage<@Nullable Void> stopped = server.shutdown();
                    AppFixtureSupport.get(stopped);

                    AppFixtureSupport.get(listener.closed());
                    assertThat(done(listener.closed())).isTrue();
                    final CloseNotice notice = serverFixture.result(serverSide.closed());
                    assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
                    assertThat(notice.sender()).hasValue(CloseNotice.Sender.LOCAL);
                    assertThat(clientFixture.result(clientSide.closed()).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
                    assertThat(server.shutdownResult().isDone()).isTrue();
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
                    assertThat(server.shutdownResult().resultNow().remainingResources())
                            .isEmpty();
                    AppFixtureSupport.get(server.resourcesTerminated());
                    assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();

                    assertThat(serverFixture.execution().poolIsShutdown()).isFalse();
                }
            }
        });
    }

    @Test
    void afterShutdownNoNewListenerOrConnectionIsAccepted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final NioStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                            .handler(r -> {})
                            .build();
                    final Listener listener = listen(server);
                    final NioStrandClient client = clientFixture.clientBuilder().build();
                    AppFixtureSupport.get(server.shutdown());
                    AppFixtureSupport.get(client.shutdown());

                    org.assertj.core.api.Assertions.assertThatCode(
                                    () -> AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback())))
                            .isInstanceOf(ExecutionException.class)
                            .hasCauseInstanceOf(IllegalStateException.class);
                    final NioConnectAttempt attempt = client.connectAttempt(AppFixtureSupport.loopback(listener));
                    org.assertj.core.api.Assertions.assertThatCode(() -> AppFixtureSupport.get(attempt.result()))
                            .isInstanceOf(ExecutionException.class)
                            .hasCauseInstanceOf(PreparationFailedException.class);
                    AppFixtureSupport.get(attempt.transportReleased());
                    assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();
                    assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater())
                            .isZero();
                }
            }
        });
    }

    @Test
    void clientShutdownCancelsInFlightAttemptsAndClosesEstablishedConnections()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final CountDownLatch authEntered = new CountDownLatch(1);
                    final CompletableFuture<@Nullable Void> releaseAuth = new CompletableFuture<>();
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
                    final NioConnectAttempt attempt = client.connectAttempt(AppFixtureSupport.loopback(listener));
                    if (!authEntered.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("authEntered did not reach its gate");
                    }

                    AppFixtureSupport.get(client.shutdown());
                    releaseAuth.complete(null);

                    org.assertj.core.api.Assertions.assertThatCode(() -> AppFixtureSupport.get(attempt.result()))
                            .isInstanceOf(ExecutionException.class)
                            .hasCauseInstanceOf(PreparationFailedException.class);
                    AppFixtureSupport.get(attempt.transportReleased());
                    assertThat(client.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
                    AppFixtureSupport.get(client.resourcesTerminated());
                    assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                            .isZero();
                }
            }
        });
    }

    @Test
    void connectionsWithPendingWorkAreAbortedWhenTheGraceExpires()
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
                    final NioStrandConnection client = connect(
                            clientFixture.clientBuilder().handler(r -> {}).build(), listener);

                    final NioStrandConnection accepted = serverSide.get(15, TimeUnit.SECONDS);
                    final RequestHandle pending = accepted.request(Request.of(TYPE, bytes("never answered")));
                    final long start = System.nanoTime();

                    AppFixtureSupport.get(server.shutdown());

                    assertThat(System.nanoTime() - start)
                            .isGreaterThanOrEqualTo(Duration.ofMillis(300).toNanos());
                    final RequestResult outcome = serverFixture.result(pending.result());
                    assertThat(outcome.status()).isEqualTo(Status.UNAVAILABLE);
                    assertThat(outcome.certainty()).isNotEqualTo(Certainty.RESPONSE);
                    assertThat(serverFixture.result(accepted.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
                    assertThat(client).isNotNull();
                }
            }
        });
    }

    @Test
    void repeatedShutdownReturnsTheSameOutcomeAndNeverExtendsTheDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final SkewClock clock = new SkewClock();
                    final CountDownLatch handling = new CountDownLatch(1);
                    final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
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
                    if (!handling.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("handling did not reach its gate");
                    }

                    final CompletionStage<@Nullable Void> first = server.shutdown();
                    clock.advance(Duration.ofSeconds(2));
                    final CompletionStage<@Nullable Void> second = server.shutdown();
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
                    AppFixtureSupport.get(server.resourcesTerminated());
                }
            }
        });
    }

    @Test
    void aMissedDeadlineIsKeptWithTheRemainingResourcesAndNeverTurnsIntoSuccess()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Assertions.assertAll(() -> {
            try (final AppFixture serverFixture = AppFixtureFactory.plain()) {
                try (final AppFixture clientFixture = AppFixtureFactory.plain()) {
                    final CountDownLatch handling = new CountDownLatch(1);
                    final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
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
                    if (!handling.await(15, TimeUnit.SECONDS)) {
                        throw new AssertionError("handling did not reach its gate");
                    }

                    final CompletionStage<@Nullable Void> stopped = server.shutdown();

                    org.assertj.core.api.Assertions.assertThatCode(() -> AppFixtureSupport.get(stopped))
                            .isInstanceOf(ExecutionException.class)
                            .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
                    final ShutdownResult result = server.shutdownResult().resultNow();
                    assertThat(result.kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
                    assertThat(result.remainingResources()).containsEntry(Resource.HANDLER_TASKS, 1L);
                    final Throwable cause;
                    try {
                        AppFixtureSupport.get(stopped);
                        throw new AssertionError("기한 초과여야 한다");
                    } catch (ExecutionException e) {
                        cause = e.getCause();
                    }
                    assertThat(cause)
                            .isInstanceOfSatisfying(
                                    ShutdownDeadlineExceededException.class,
                                    timeout -> assertThat(timeout.remainingResources())
                                            .isEqualTo(result.remainingResources()));

                    assertThat(done(server.resourcesTerminated())).isFalse();
                    releaseHandler.complete(null);
                    AppFixtureSupport.get(server.resourcesTerminated());
                    assertThat(server.shutdownResult().resultNow()).isSameAs(result);
                    assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
                    assertThat(stopped.toCompletableFuture()).isCompletedExceptionally();
                }
            }
        });
    }

    private static final class SkewClock implements LongSupplier {
        private final AtomicLong skew = new AtomicLong();

        @Override
        public long getAsLong() {
            return System.nanoTime() + skew.get();
        }

        void advance(final Duration duration) {
            skew.addAndGet(duration.toNanos());
        }
    }
}
