package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyConnectAttemptTest {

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

    private Listener listen(final NettyStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static InetAddress loopback(final int last) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[] {127, 0, 0, (byte) last});
    }

    private static NettyStrandServer.Builder accepting(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(credentials -> AuthenticationResult.accepted("peer"));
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

    private static PreparationFailure failureOf(final NettyConnectAttempt attempt) throws Exception {
        return failureOf(AppFixture.cf(attempt.result()));
    }

    private static PreparationFailure failureOf(final CompletableFuture<?> stage) throws Exception {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(PreparationFailedException.class);
            return ((PreparationFailedException) e.getCause()).failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    @Test
    void cancellingAnAttemptStuckInAuthenticationFailsItAsCancelledAndReleasesTheTransport() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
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
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(attempt.cancel()).isTrue();

        final PreparationFailure failure = failureOf(attempt);
        assertThat(failure.cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        assertThat(server.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                .isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
        assertThat(factoryRuns).hasValue(0);
    }

    @Test
    void aCancelThatArrivesAfterSuccessHasNoEffectAndTheConnectionStaysUsable() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = accepting(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        final NettyStrandConnection connection = AppFixture.get(attempt.result());

        assertThat(attempt.cancel()).isFalse();

        assertThat(clientFixture
                        .result(connection
                                .request(Request.of(AppFixture.TYPE, new byte[0]))
                                .result())
                        .status())
                .isEqualTo(Status.OK);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isEqualTo(1);
        connection.abort();
    }

    @Test
    void cancellingTheResultFutureDoesNotCancelTheAttempt() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));

        assertThat(attempt.result().cancel(true)).isFalse();
        assertThat(attempt.transportReleased().cancel(true)).isFalse();

        final NettyStrandConnection connection = AppFixture.get(attempt.result());
        assertThat(connection).isNotNull();
        connection.abort();
    }

    @Test
    void addressesAreTriedOneAtATimeInOrderAndTheFirstThatConnectsWins() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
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

        assertThat(tried).containsExactly("some-host");
        assertThat(clientFixture
                        .result(connection
                                .request(Request.of(AppFixture.TYPE, new byte[0]))
                                .result())
                        .status())
                .isEqualTo(Status.OK);
        connection.abort();
    }

    @Test
    void theLastAddressFailureIsReportedWhenEveryAddressFails() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> new InetAddress[] {loopback(2), loopback(3)})
                .build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 1)));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ConnectException.class);
        assertThat(failure.cause().getMessage()).contains("127.0.0.3");
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void theDeadlineIncludesAddressResolutionAndALateResolutionNeverOpensASocket() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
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

            assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            assertThat(failure.cause()).isInstanceOf(PreparationDeadlineExceededException.class);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isEqualTo(1);
            hold.countDown();
            awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
            assertThatThrownBy(() -> {
                        try (Socket late = watcher.accept()) {
                            throw new AssertionError("늦은 해석 결과로 소켓을 열었다: " + late);
                        }
                    })
                    .isInstanceOf(SocketTimeoutException.class);
        }
    }

    @Test
    void cancellingWhileResolvingEndsTheAttemptAtOnceAndTheResolveSlotStaysUntilItReturns() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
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
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(attempt.cancel()).isTrue();

        assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
    }

    @Test
    void anExecutorThatRejectsTheResolutionFailsTheConnectionStageAndReturnsTheSlot() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandClient client = fixture.clientBuilder().build();
        fixture.executor.rejecting = true;

        final PreparationFailure failure =
                failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("localhost", 9)));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aResolverThatThrowsFailsTheConnectionStageWithThatCauseAndReturnsTheSlot() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final IllegalStateException boom = new IllegalStateException("resolver bug");
        final NettyStrandClient client = fixture.clientBuilder()
                .resolver(host -> {
                    throw boom;
                })
                .build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isSameAs(boom);
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
    }

    @Test
    void whenTheExecutorRejectsTheNotificationTheStageFailsWithTheRejectionAndNoThreadIsSpawned() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        clientFixture.executor.rejecting = true;

        final PreparationFailure failure = failureOf(client.connectAttempt(AppFixture.loopback(listener)));

        assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
        assertThat(Thread.getAllStackTraces().keySet())
                .noneMatch(thread -> thread.getName().equals("strand-netty-notify"));
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aPeerRequestCoalescedWithTheAuthAckInOneReadNeverReachesTheClientHandlerAfterTheRejectedNotification()
            throws Exception {
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        try (CoalescingPeer peer = new CoalescingPeer(AppFixture.TYPE)) {
            final NettyStrandClient client = clientFixture
                    .clientBuilder()
                    .handler(request -> {
                        handled.incrementAndGet();
                        request.respond(Status.OK, new byte[0]);
                    })
                    .build();
            clientFixture.executor.rejectNextReadyNotification();
            final InetSocketAddress addr = peer.address();

            final PreparationFailure failure = failureOf(client.connectAttempt(addr));
            Thread.sleep(300);

            assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
            assertThat(handled).hasValue(0);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
    }

    @Test
    void aPeerRequestArrivingAfterTheRejectedReadyNotificationNeverReachesTheClientHandler() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        final CountDownLatch stop = new CountDownLatch(1);
        final NettyStrandServer app = accepting(server)
                .handlerFactory(connection -> {
                    final Thread sender = new Thread(() -> {
                        try {
                            while (!stop.await(1, TimeUnit.MILLISECONDS)) {
                                connection.request(Request.of(AppFixture.TYPE, new byte[0]));
                            }
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    sender.setDaemon(true);
                    sender.start();
                    return PreparedHandler.of(request -> {});
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture
                .clientBuilder()
                .handler(request -> {
                    handled.incrementAndGet();
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        clientFixture.executor.rejectNextReadyNotification();

        final PreparationFailure failure = failureOf(client.connectAttempt(AppFixture.loopback(listener)));
        Thread.sleep(300);
        stop.countDown();

        assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
        assertThat(handled).hasValue(0);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aResolverThatFindsNoAddressFailsTheConnectionStageAsAnUnknownHost() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandClient client =
                fixture.clientBuilder().resolver(host -> new InetAddress[0]).build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
    }

    @Test
    void aResolverThatReturnsNothingIsTreatedAsFindingNoAddress() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandClient client =
                fixture.clientBuilder().resolver(host -> new InetAddress[0]).build();

        final PreparationFailure failure = failureOf(client.connectAttempt(InetSocketAddress.createUnresolved("h", 9)));

        assertThat(failure.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void repeatingACancelBeforeTheAttemptEndsIsAcceptedAgainWithoutExtraEffect() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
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
        final NettyConnectAttempt attempt = client.connectAttempt(InetSocketAddress.createUnresolved("slow", 9));
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(attempt.cancel()).isTrue();
        attempt.cancel();

        assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
        hold.countDown();
        assertThat(attempt.cancel()).isFalse();
    }

    @Test
    void aServerWhoseExecutorRejectsTheReadyNotificationKeepsTheConnection() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = accepting(server)
                .handlerFactory(connection -> PreparedHandler.of(request -> request.respond(Status.OK, new byte[0])))
                .build();
        final Listener listener = listen(app);
        server.executor.rejectTaskNumber(4);

        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        assertThat(clientFixture
                        .requestWhenServed(connection, Request.of(AppFixture.TYPE, new byte[0]))
                        .status())
                .isEqualTo(Status.OK);
        connection.abort();
    }

    @Test
    void cancellingWhileTheTcpConnectIsPendingEndsTheAttemptAsCancelledAndClosesTheChannel() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket first = new Socket(InetAddress.getLoopbackAddress(), silent.getLocalPort());
                Socket second = new Socket()) {
            assertThat(first.isConnected()).isTrue();
            second.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()), 1000);
            final NettyStrandClient client = fixture.clientBuilder().build();
            final NettyConnectAttempt attempt = client.connectAttempt(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), silent.getLocalPort()));
            Thread.sleep(300);

            assertThat(attempt.cancel()).isTrue();

            assertThat(failureOf(attempt).cause()).isInstanceOf(ConnectionAttemptCancelledException.class);
            AppFixture.get(attempt.transportReleased());
            assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                    .isZero();
        }
    }

    private static List<Throwable> rootCauses(final Throwable failure) {
        final List<Throwable> chain = new ArrayList<>();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            chain.add(t);
        }
        return chain;
    }
}
