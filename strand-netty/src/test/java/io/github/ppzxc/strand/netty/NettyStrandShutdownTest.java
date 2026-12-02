package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.api.Status;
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
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyStrandShutdownTest extends NettyStrandShutdownWork2 {
    static final class SwallowingExecutor implements Executor {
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
        final NettyStrandServer.Admission.Acceptor acceptor =
                server.new Admission(new InetSocketAddress(0), Transport.tcp()).new Acceptor();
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
}
