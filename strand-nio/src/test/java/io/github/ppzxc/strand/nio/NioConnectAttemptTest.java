package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NioConnectAttemptTest {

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

    private Listener listen(final NioStrandServer server) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    private static NioStrandServer.Builder accepting(final AppFixture fixture) {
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

    private static PreparationFailure failureOf(final CompletableFuture<?> stage) throws Exception {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof java.util.concurrent.CompletionException) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(PreparationFailedException.class);
            return ((PreparationFailedException) cause).failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    @Test
    void cancellingAnAttemptStuckInAuthenticationFailsItAsCancelledAndReleasesTheTransport() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final AtomicInteger factoryRuns = new AtomicInteger();
        final NioStrandServer server = fixture.serverBuilder()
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
        final NioStrandClient client = fixture.clientBuilder().build();
        final NioConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(attempt.cancel()).isTrue();

        final PreparationFailure failure = failureOf(attempt.result().toCompletableFuture());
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
        final NioStrandServer app = accepting(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        final NioConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener));
        final NioStrandConnection connection = AppFixture.get(attempt.result());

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
    void addressesAreTriedOneAtATimeInOrderAndTheFirstThatConnectsWins() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        final List<String> tried = new CopyOnWriteArrayList<>();

        final NioStrandClient client = clientFixture
                .clientBuilder()
                .resolver(host -> {
                    tried.add(host);
                    return new InetAddress[] {InetAddress.getByName("127.0.0.2"), InetAddress.getByName("127.0.0.1")};
                })
                .build();

        final NioStrandConnection connection =
                AppFixture.get(client.connect(InetSocketAddress.createUnresolved("some-host", port)));

        assertThat(tried).containsExactly("some-host");
        connection.abort();
    }

    @Test
    void theLastAddressFailureIsReportedWhenEveryAddressFails() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NioStrandClient client = fixture.clientBuilder()
                .resolver(host ->
                        new InetAddress[] {InetAddress.getByName("127.0.0.2"), InetAddress.getByName("127.0.0.3")})
                .build();

        final PreparationFailure failure = failureOf(
                client.connect(InetSocketAddress.createUnresolved("h", 1)).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(java.net.ConnectException.class);
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
    }

    @Test
    void theDeadlineIncludesAddressResolutionAndALateResolutionNeverOpensASocket() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        try (ServerSocket watcher = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            watcher.setSoTimeout(700);
            final NioStrandClient client = fixture.clientBuilder()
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

            final PreparationFailure failure =
                    failureOf(client.connect(InetSocketAddress.createUnresolved("slow-host", watcher.getLocalPort()))
                            .toCompletableFuture());

            assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            assertThat(failure.cause()).isInstanceOf(SocketTimeoutException.class);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);

            assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isEqualTo(1);
            hold.countDown();
            awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
            try {
                watcher.accept().close();
                throw new AssertionError("늦은 해석 결과로 소켓을 열었다");
            } catch (SocketTimeoutException expected) {

            }
        }
    }

    @Test
    void cancellingWhileResolvingEndsTheAttemptAtOnceAndTheResolveSlotStaysUntilItReturns() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final NioStrandClient client = fixture.clientBuilder()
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
        final NioConnectAttempt attempt = client.connectAttempt(InetSocketAddress.createUnresolved("slow-host", 9));
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(attempt.cancel()).isTrue();

        assertThat(failureOf(attempt.result().toCompletableFuture()).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        AppFixture.get(attempt.transportReleased());
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isEqualTo(1);
        hold.countDown();
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
    }

    @Test
    void anExecutorThatRejectsTheResolutionFailsTheConnectionStageAndReturnsTheSlot() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NioStrandClient client = fixture.clientBuilder().build();
        fixture.executor.rejecting = true;

        final PreparationFailure failure = failureOf(client.connect(InetSocketAddress.createUnresolved("localhost", 9))
                .toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void theClientReservesPreparationBytesBeforeResolvingAndReturnsThemWhenTheConnectionEnds() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final byte[] secret = "client-secret".getBytes(StandardCharsets.UTF_8);
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", secret))
                .build();

        final NioStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        assertThat(client.resourceUsage(Resource.PREPARATION_BYTES).highWater()).isGreaterThanOrEqualTo(secret.length);
        connection.abort();
        AppFixture.get(connection.closed().toCompletionStage(clientFixture.pool));
        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
    }

    @Test
    void aClientWithoutEnoughPreparationBytesFailsLocallyAndReservesNothing() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final NioStrandClient client = fixture.clientBuilder()
                .credentials(Credentials.of("TOKEN", "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                .build();

        final PreparationFailure failure =
                failureOf(client.connect(new InetSocketAddress("127.0.0.1", 9)).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        assertThat(client.resourceUsage(Resource.PREPARATION_BYTES).current()).isZero();
        assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
    }

    @Test
    void theServerReservesTheCredentialBytesBeforeCopyingThemAndReturnsThemWhenTheVerifierReturns() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch hold = new CountDownLatch(1);
        final byte[] secret = "server-side-secret".getBytes(StandardCharsets.UTF_8);
        final NioStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    entered.countDown();
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .build();
        final Listener listener = listen(app);
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", secret))
                .build();
        final CompletableFuture<NioStrandConnection> attempt =
                client.connect(AppFixture.loopback(listener)).toCompletableFuture();
        assertThat(entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(app.resourceUsage(Resource.PREPARATION_BYTES).current()).isEqualTo(secret.length + "TOKEN".length());
        hold.countDown();
        AppFixture.get(attempt).abort();
        awaitTrue(() -> app.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
    }

    @Test
    void theServerRefusesPreparationWhenTheCredentialBytesDoNotFit() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final java.util.concurrent.BlockingQueue<PreparationFailure> failures =
                new java.util.concurrent.LinkedBlockingQueue<>();
        final AtomicInteger verified = new AtomicInteger();
        final NioStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    verified.incrementAndGet();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .credentials(Credentials.of("TOKEN", "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                .build();
        final CompletableFuture<NioStrandConnection> attempt =
                client.connect(AppFixture.loopback(listener)).toCompletableFuture();

        final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        assertThat(verified).hasValue(0);
        assertThat(app.resourceUsage(Resource.AUTHENTICATION_TASKS).current()).isZero();
        assertThat(failureOf(attempt)).isNotNull();
    }

    @Test
    void whenTheExecutorRejectsTheNotificationTheStageFailsWithTheRejectionAndNoThreadIsSpawned() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer app = accepting(server).handler(request -> {}).build();
        final Listener listener = listen(app);
        final NioStrandClient client = clientFixture.clientBuilder().build();
        clientFixture.executor.rejecting = true;

        final PreparationFailure failure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());

        assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);

        assertThat(Thread.getAllStackTraces().keySet())
                .noneMatch(thread -> thread.getName().equals("strand-nio-notify"));
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aPeerRequestCoalescedWithTheAuthAckInOneReadNeverReachesTheClientHandlerAfterTheRejectedNotification()
            throws Exception {
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger handled = new AtomicInteger();
        try (CoalescingPeer peer = new CoalescingPeer(AppFixture.TYPE)) {
            final NioStrandClient client = clientFixture
                    .clientBuilder()
                    .handler(request -> {
                        handled.incrementAndGet();
                        request.respond(Status.OK, new byte[0]);
                    })
                    .build();
            clientFixture.executor.rejectNextReadyNotification();
            final java.net.InetSocketAddress addr = peer.address();

            final PreparationFailure failure = failureOf(client.connect(addr).toCompletableFuture());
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
        final NioStrandServer app = accepting(server)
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
        final NioStrandClient client = clientFixture
                .clientBuilder()
                .handler(request -> {
                    handled.incrementAndGet();
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        clientFixture.executor.rejectNextReadyNotification();

        final PreparationFailure failure =
                failureOf(client.connect(AppFixture.loopback(listener)).toCompletableFuture());
        Thread.sleep(300);
        stop.countDown();

        assertThat(rootCauses(failure.cause())).anyMatch(t -> t instanceof RejectedExecutionException);
        assertThat(handled).hasValue(0);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    @Test
    void aServerWhoseExecutorRejectsTheReadyNotificationKeepsTheConnection() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NioStrandServer app = accepting(server)
                .handlerFactory(connection -> PreparedHandler.of(request -> request.respond(Status.OK, new byte[0])))
                .build();
        final Listener listener = listen(app);

        server.executor.rejectTaskNumber(4);

        final NioStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        assertThat(clientFixture
                        .requestWhenServed(connection, Request.of(AppFixture.TYPE, new byte[0]))
                        .status())
                .isEqualTo(Status.OK);
        connection.abort();
    }

    @Test
    void aResolverThatThrowsFailsTheConnectionStageWithThatCauseAndReturnsTheSlot() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final IllegalStateException boom = new IllegalStateException("resolver bug");
        final NioStrandClient client = fixture.clientBuilder()
                .resolver(host -> {
                    throw boom;
                })
                .build();

        final PreparationFailure failure = failureOf(
                client.connect(InetSocketAddress.createUnresolved("h", 9)).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isSameAs(boom);
        awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
    }

    @Test
    void resolvedAddressesAreReservedAsPreparationBytesBeforeTheyAreKept() throws Exception {

        final AppFixture fixture =
                track(new AppFixture.Spec().preparationBytes(4, 4).plain());
        final NioStrandClient client = fixture.clientBuilder()
                .resolver(host -> new InetAddress[] {InetAddress.getByName("127.0.0.1")})
                .build();

        final PreparationFailure failure = failureOf(
                client.connect(InetSocketAddress.createUnresolved("h", 9)).toCompletableFuture());

        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARATION_BYTES);
        awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
        awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
    }

    private static List<Throwable> rootCauses(final Throwable failure) {
        final List<Throwable> chain = new java.util.ArrayList<>();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            chain.add(t);
        }
        return chain;
    }
}
