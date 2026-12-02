package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyConnectAttemptTest extends NettyConnectAttemptWork4 {
    @Test
    void cancellingAnAttemptStuckInAuthenticationFailsItAsCancelledAndReleasesTheTransport()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final AtomicInteger factoryRuns = new AtomicInteger();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> {
                    entered.countDown();
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handlerFactory(connection -> {
                    factoryRuns.incrementAndGet();
                    return PreparedHandler.of(r -> {});
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        softly.assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        softly.assertThat(attempt.cancel()).isTrue();

        final PreparationFailure failure = failureOf(attempt);
        softly.assertThat(failure.cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertThat(server.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                .isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        softly.assertThat(factoryRuns).hasValue(0);
        softly.assertAll();
    }

    @Test
    void aCancelThatArrivesAfterSuccessHasNoEffectAndTheConnectionStaysUsable()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = accepting(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        final NettyStrandConnection connection = AppFixture.get(attempt.result());

        softly.assertThat(attempt.cancel()).isFalse();

        softly.assertThat(clientFixture
                        .result(connection
                                .request(Request.of(AppFixture.TYPE, new byte[0]))
                                .result())
                        .status())
                .isEqualTo(Status.OK);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isEqualTo(1);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void cancellingTheResultFutureDoesNotCancelTheAttempt()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));

        softly.assertThat(attempt.result().cancel(true)).isFalse();
        softly.assertThat(attempt.transportReleased().cancel(true)).isFalse();

        final NettyStrandConnection connection = AppFixture.get(attempt.result());
        softly.assertThat(connection).isNotNull();
        connection.abort();
        softly.assertAll();
    }

    @Test
    void addressesAreTriedOneAtATimeInOrderAndTheFirstThatConnectsWins()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = accepting(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        final List<String> tried = new CopyOnWriteArrayList<>();
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .resolver(host -> {
                    tried.add(host);
                    return new InetAddress[] {loopback(2), InetAddress.getLoopbackAddress()};
                })
                .build();

        final NettyStrandConnection connection =
                AppFixture.get(client.connect(InetSocketAddress.createUnresolved("some-host", port)));

        softly.assertThat(tried).containsExactly("some-host");
        softly.assertThat(clientFixture
                        .result(connection
                                .request(Request.of(AppFixture.TYPE, new byte[0]))
                                .result())
                        .status())
                .isEqualTo(Status.OK);
        connection.abort();
        softly.assertAll();
    }

    @Test
    void theLastAddressFailureIsReportedWhenEveryAddressFails()
            throws InterruptedException, ExecutionException, TimeoutException, UnknownHostException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> new InetAddress[] {loopback(2), loopback(3)})
                .build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 1)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(ConnectException.class);
        softly.assertThat(failure.cause().getMessage()).contains(loopback(3).getHostAddress());
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                .isZero();
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }

    @Test
    void theDeadlineIncludesAddressResolutionAndALateResolutionNeverOpensASocket()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        try (ServerSocket watcher = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            watcher.setSoTimeout(700);
            final NettyStrandClient client = fixture.clientBuilder()
                    .preparationDeadline(Duration.ofMillis(300))
                    .resolver(host -> {
                        try {
                            hold.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return new InetAddress[] {InetAddress.getLoopbackAddress()};
                    })
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connectAttempt(InetSocketAddress.createUnresolved("slow-host", watcher.getLocalPort())));

            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                    .isEqualTo(1);
            hold.countDown();
            awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
            softly.assertThatThrownBy(() -> {
                        final Socket late = watcher.accept();
                        late.close();
                        throw new AssertionError("늦은 해석 결과로 소켓을 열었다: " + late);
                    })
                    .isInstanceOf(SocketTimeoutException.class);
        }
        softly.assertAll();
    }

    @Test
    void cancellingWhileResolvingEndsTheAttemptAtOnceAndTheResolveSlotStaysUntilItReturns()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> {
                    entered.countDown();
                    try {
                        hold.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new InetAddress[] {InetAddress.getLoopbackAddress()};
                })
                .build();
        final NettyConnectAttempt attempt = client.connectAttempt(InetSocketAddress.createUnresolved("slow-host", 9));
        softly.assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        softly.assertThat(attempt.cancel()).isTrue();

        softly.assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                .isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void anExecutorThatRejectsTheResolutionFailsTheConnectionStageAndReturnsTheSlot()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder().build();
        fixture.rejectExecutorTasks();

        final PreparationFailure failure =
                failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("localhost", 9)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        softly.assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current())
                .isZero();
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }

    @Test
    void aResolverThatThrowsFailsTheConnectionStageWithThatCauseAndReturnsTheSlot()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final IllegalStateException boom = new IllegalStateException("resolver bug");
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> {
                    throw boom;
                })
                .build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        softly.assertThat(failure.cause()).isSameAs(boom);
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
        softly.assertAll();
    }

    @Test
    void whenTheExecutorRejectsTheNotificationTheStageFailsWithTheRejectionAndNoThreadIsSpawned()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        clientFixture.rejectExecutorTasks();

        final PreparationFailure failure = failureOf(client.connectAttempt(AppFixture.loopback(listener)));

        softly.assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
        softly.assertThat(Thread.getAllStackTraces().keySet())
                .noneMatch(thread -> Objects.equals(thread.getName(), "strand-netty-notify"));
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        softly.assertAll();
    }
}
