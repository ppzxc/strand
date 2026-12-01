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
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandShutdownTest {

    private static final String HELD_PAYLOAD = "hold";

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    private static NettyStrandServer.Builder server(
            final AppFixture fixture, final Duration grace, final Duration deadline) {
        return fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .shutdownGrace(grace)
                .shutdownDeadline(deadline);
    }

    private Listener listen(final NettyStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    private NettyStrandConnection connect(final NettyStrandClient client, final Listener listener)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
    }

    private static final class SwallowingExecutor implements Executor {
        private final Executor delegate;
        final AtomicBoolean swallowing = new AtomicBoolean();

        SwallowingExecutor(final Executor delegate) {
            this.delegate = delegate;
        }

        void swallow() {
            swallowing.set(true);
        }

        @Override
        public void execute(final Runnable task) {
            if (!swallowing.get()) {
                delegate.execute(task);
            }
        }
    }

    @Test
    void shutdownStopsIntakeClosesListenersAndConnectionsAndCompletesOnlyAfterTheRealCleanup()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(5), Duration.ofSeconds(10))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, bytes("ok")));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        final NettyStrandConnection serverSide = accepted.get(15, TimeUnit.SECONDS);
        softly.assertThat(server.shutdownResult().isDone()).isFalse();
        softly.assertThat(server.resourcesTerminated().isDone()).isFalse();

        final Future<@Nullable Void> stopped = server.shutdown();
        AppFixture.get(stopped);

        AppFixture.get(listener.closed());
        softly.assertThat(listener.closed().isDone()).isTrue();
        final CloseNotice notice = serverFixture.result(serverSide.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).hasValue(CloseNotice.Sender.LOCAL);
        softly.assertThat(clientFixture.result(clientSide.closed()).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(server.shutdownResult().isDone()).isTrue();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertThat(server.shutdownResult().resultNow().remainingResources())
                .isEmpty();
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(serverFixture.poolIsShutdown()).isFalse();
        softly.assertThat(serverFixture.groupIsShuttingDown()).isFalse();
        softly.assertThat(serverFixture.eventLoopProbe()).isEqualTo("alive");
        softly.assertAll();
    }

    @Test
    void shutdownReturnsTheSameUncancellableFutureAndResourcesTerminatedIsUncancellable()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        listen(server);

        final Future<@Nullable Void> first = server.shutdown();
        final Future<@Nullable Void> second = server.shutdown();

        softly.assertThat(second).isSameAs(first);
        softly.assertThat(first.cancel(true)).isFalse();
        softly.assertThat(server.resourcesTerminated().cancel(true)).isFalse();
        AppFixture.get(first);
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdown()).isSameAs(first);
        softly.assertThat(server.resourcesTerminated()).isSameAs(server.resourcesTerminated());
        softly.assertAll();
    }

    @Test
    void afterShutdownNoNewListenerOrConnectionIsAccepted()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        AppFixture.get(server.shutdown());
        AppFixture.get(client.shutdown());

        softly.assertThatThrownBy(() -> AppFixture.get(server.listen(AppFixture.anyLoopback())))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result()))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).highWater())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aChannelAcceptedAfterShutdownStartedIsClosedWithoutKeepingAnyReservation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final NettyStrandServer.Acceptor acceptor = server.new Acceptor();
        final EmbeddedChannel listening = new EmbeddedChannel(acceptor);
        closeables.track(listening::finishAndReleaseAll);
        final ChannelHandlerContext context = listening.pipeline().context(acceptor);
        final ServerSocketChannel bound = closeables.track(ServerSocketChannel.open());
        bound.bind(AppFixture.anyLoopback());
        final SocketChannel peer = closeables.track(SocketChannel.open(bound.getLocalAddress()));
        final SocketChannel accepted = closeables.track(bound.accept());
        AppFixture.get(server.shutdown());

        acceptor.channelRead(context, new StrandChannel(listening, accepted));

        softly.assertThat(accepted.isOpen()).isFalse();
        softly.assertThat(peer.read(ByteBuffer.allocate(1))).isEqualTo(-1);
        softly.assertThat(server.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(server.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void aListenAlreadyInFlightWhenShutdownStartsIsClosedAndShutdownWaitsForIt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(5))
                .handler(r -> {})
                .build();
        final CountDownLatch release = new CountDownLatch(1);
        serverFixture.blockEventLoops(release);
        final Future<Listener> listening = server.listen(AppFixture.anyLoopback());

        final Future<@Nullable Void> stopped = server.shutdown();
        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        release.countDown();

        softly.assertThatThrownBy(() -> AppFixture.get(listening)).isInstanceOf(ExecutionException.class);
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }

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
        final Listener listener = listen(server);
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
                    try {
                        if (!releaseResolver.await(60, TimeUnit.SECONDS)) {
                            throw new AssertionError("이름 해석 작업이 해제되지 않았다");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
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

    @Test
    void aConnectionStillPreparingIsEndedByTheGraceAndShutdownWaitsForTheAuthenticationToReturn()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch authEntered = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseAuth = new CompletableFuture<>();
        final NettyStrandServer server = serverFixture
                .serverBuilder()
                .shutdownGrace(Duration.ofMillis(100))
                .shutdownDeadline(Duration.ofMillis(500))
                .authenticate(c -> {
                    authEntered.countDown();
                    releaseAuth.get(60, TimeUnit.SECONDS);
                    return AuthenticationResult.accepted("p");
                })
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyConnectAttempt attempt =
                clientFixture.clientBuilder().build().connectAttempt(AppFixture.loopback(listener));
        softly.assertThat(authEntered.await(15, TimeUnit.SECONDS)).isTrue();

        final Future<@Nullable Void> stopped = server.shutdown();

        softly.assertThatThrownBy(() -> AppFixture.get(stopped))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        final ShutdownResult result = server.shutdownResult().resultNow();
        softly.assertThat(result.remainingResources()).containsEntry(Resource.AUTHENTICATION_TASKS, 1L);
        softly.assertThat(result.remainingResources()).doesNotContainKey(Resource.TRANSPORTS);
        softly.assertThatThrownBy(() -> AppFixture.get(attempt.result())).isInstanceOf(ExecutionException.class);
        softly.assertThat(server.resourcesTerminated().isDone()).isFalse();
        releaseAuth.complete(null);
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                .isZero();
        softly.assertThat(server.shutdownResult().resultNow()).isSameAs(result);
        softly.assertAll();
    }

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
    void shutdownCompletesEvenWhenTheAppExecutorAcceptsWorkButNeverRunsIt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final SwallowingExecutor swallowing = new SwallowingExecutor(serverFixture.pool);
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(1), Duration.ofSeconds(10))
                .executor(swallowing)
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection clientSide =
                connect(clientFixture.clientBuilder().build(), listener);
        swallowing.swallow();

        final Future<@Nullable Void> stopped = server.shutdown();

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        AppFixture.get(listener.closed());
        softly.assertThat(server.shutdownResult().isDone()).isTrue();
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertThat(clientFixture.result(clientSide.closed()).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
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
            final Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                futures.add(server.shutdown());
            });
            thread.start();
            threads.add(thread);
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

    @Test
    void aListenerThatCannotBeClosedYetIsReportedAsRemainingAndCompletesOnceTheLoopRuns()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = server(serverFixture, Duration.ofMillis(50), Duration.ofMillis(300))
                .handler(r -> {})
                .build();
        final Listener listener = listen(server);
        final CountDownLatch release = new CountDownLatch(1);
        serverFixture.blockEventLoops(release);

        final Future<@Nullable Void> stopped = server.shutdown();

        softly.assertThatThrownBy(() -> AppFixture.get(stopped))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ShutdownDeadlineExceededException.class);
        softly.assertThat(server.shutdownResult().resultNow().remainingResources())
                .containsEntry(Resource.LISTENERS, 1L);
        softly.assertThat(listener.closed().isDone()).isFalse();
        softly.assertThat(server.resourcesTerminated().isDone()).isFalse();
        release.countDown();
        AppFixture.get(listener.closed());
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.DEADLINE_EXCEEDED);
        softly.assertAll();
    }

    @Test
    void anInterruptedSupervisorStillWaitsForTheRealEventsAndFinishes()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture serverFixture = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch handling = new CountDownLatch(1);
        final CompletableFuture<@Nullable Void> releaseHandler = new CompletableFuture<>();
        final NettyStrandServer server = server(serverFixture, Duration.ofSeconds(60), Duration.ofSeconds(120))
                .handler(request -> {
                    handling.countDown();
                    releaseHandler.get(60, TimeUnit.SECONDS);
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                connect(clientFixture.clientBuilder().build(), listener);
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes(HELD_PAYLOAD)), true);
        softly.assertThat(handling.await(15, TimeUnit.SECONDS)).isTrue();
        final Set<Thread> before = supervisors();
        final Future<@Nullable Void> stopped = server.shutdown();
        final Set<Thread> started = supervisors();
        started.removeAll(before);
        softly.assertThat(started).hasSize(1);
        final Thread supervisor = started.iterator().next();

        supervisor.interrupt();
        releaseHandler.complete(null);

        AppFixture.get(stopped);
        AppFixture.get(server.resourcesTerminated());
        softly.assertThat(server.shutdownResult().resultNow().kind()).isEqualTo(ShutdownKind.COMPLETED);
        softly.assertAll();
    }

    private static Set<Thread> supervisors() {
        final Set<Thread> found = new HashSet<>();
        for (final Thread thread : Thread.getAllStackTraces().keySet()) {
            if (Objects.equals(thread.getName(), "strand-netty-shutdown") && thread.isAlive()) {
                found.add(thread);
            }
        }
        return found;
    }
}
