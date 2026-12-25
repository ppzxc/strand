package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class NioConnectAttemptTest extends NioConnectAttemptFixture {

    private static final String AUTH_SCHEME = "TOKEN";

    @Nested
    class ConnectionAttemptLifecycleTests {
        @Test
        void cancellingAnAttemptStuckInAuthenticationFailsItAsCancelledAndReleasesTheTransport()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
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
            final NioConnectAttempt attempt = client.connectAttempt(AppFixtureSupport.loopback(listener));
            final boolean authEntered = entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            final boolean cancelled = attempt.cancel();

            final PreparationFailure failure = failureOf(attempt.result().toCompletableFuture());
            AppFixtureSupport.get(attempt.transportReleased());
            final long clientConnections =
                    client.resourceUsage(Resource.TOTAL_CONNECTIONS).current();
            final long clientPreparing =
                    client.resourceUsage(Resource.PREPARING_CONNECTIONS).current();

            awaitTrue(() -> server.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            final long authTasksHeld =
                    server.resourceUsage(Resource.AUTHENTICATION_TASKS).current();
            hold.countDown();
            awaitTrue(() -> server.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 0);
            final long authTasksAfter =
                    server.resourceUsage(Resource.AUTHENTICATION_TASKS).current();
            assertThat(new Object[] {
                        authEntered,
                        cancelled,
                        failure.cause().getClass(),
                        clientConnections,
                        clientPreparing,
                        authTasksHeld,
                        authTasksAfter,
                        factoryRuns.get()
                    })
                    .containsExactly(true, true, ConnectionAttemptCancelledException.class, 0L, 0L, 1L, 0L, 0);
        }

        @Test
        void aCancelThatArrivesAfterSuccessHasNoEffectAndTheConnectionStaysUsable()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandServer app = accepting(server)
                    .handler(request -> request.respond(Status.OK, new byte[0]))
                    .build();
            final Listener listener = listen(app);
            final NioStrandClient client = clientFixture.clientBuilder().build();
            final NioConnectAttempt attempt = client.connectAttempt(AppFixtureSupport.loopback(listener));
            final NioStrandConnection connection = AppFixtureSupport.get(attempt.result());

            final boolean cancelled = attempt.cancel();

            final int responseStatus = clientFixture
                    .result(connection
                            .request(Request.of(AppFixture.TYPE, new byte[0]))
                            .result())
                    .status();

            AppFixtureSupport.get(attempt.transportReleased());
            assertThat(new Object[] {
                        cancelled,
                        responseStatus,
                        client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()
                    })
                    .containsExactly(false, Status.OK, 1L);
            connection.abort();
        }

        @Test
        void addressesAreTriedOneAtATimeInOrderAndTheFirstThatConnectsWins()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandServer app = accepting(server).handler(request -> {}).build();
            final Listener listener = listen(app);
            final int port = ((InetSocketAddress) listener.localAddress()).getPort();
            final List<String> tried = new CopyOnWriteArrayList<>();

            final NioStrandClient client = clientFixture
                    .clientBuilder()
                    .resolver(host -> {
                        tried.add(host);
                        return new InetAddress[] {
                            InetAddress.getByAddress(new byte[] {127, 0, 0, 2}), InetAddress.getLoopbackAddress()
                        };
                    })
                    .build();

            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(InetSocketAddress.createUnresolved("some-host", port)));

            assertThat(tried).containsExactly("some-host");
            connection.abort();
        }

        @Test
        void theLastAddressFailureIsReportedWhenEveryAddressFails()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandClient client = fixture.clientBuilder()
                    .resolver(host -> new InetAddress[] {
                        InetAddress.getByAddress(new byte[] {127, 0, 0, 2}),
                        InetAddress.getByAddress(new byte[] {127, 0, 0, 3})
                    })
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connect(InetSocketAddress.createUnresolved("h", 1)).toCompletableFuture());

            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause().getClass(),
                        client.resourceUsage(Resource.RESOLVE_TASKS).current()
                    })
                    .containsExactly(PreparationStage.CONNECTION, ConnectException.class, 0L);
        }

        @Test
        void theDeadlineIncludesAddressResolutionAndALateResolutionNeverOpensASocket()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final CountDownLatch hold = new CountDownLatch(1);
            try (ServerSocket watcher = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                watcher.setSoTimeout(700);
                final NioStrandClient client = fixture.clientBuilder()
                        .preparationDeadline(Duration.ofMillis(300))
                        .resolver(host -> {
                            AppFixtureSupport.awaitRelease(hold);
                            return new InetAddress[] {InetAddress.getLoopbackAddress()};
                        })
                        .build();

                final PreparationFailure failure = failureOf(
                        client.connect(InetSocketAddress.createUnresolved("slow-host", watcher.getLocalPort()))
                                .toCompletableFuture());

                final long resolveTasksHeld =
                        client.resourceUsage(Resource.RESOLVE_TASKS).current();
                awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);

                hold.countDown();
                awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
                requireNoSocketAccepted(watcher);
                assertThat(new Object[] {
                            failure.stage(),
                            failure.cause().getClass(),
                            resolveTasksHeld,
                            client.resourceUsage(Resource.RESOLVE_TASKS).current()
                        })
                        .containsExactly(PreparationStage.CONNECTION, SocketTimeoutException.class, 1L, 0L);
            }
        }

        @Test
        void cancellingWhileResolvingEndsTheAttemptAtOnceAndTheResolveSlotStaysUntilItReturns()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch hold = new CountDownLatch(1);
            final NioStrandClient client = fixture.clientBuilder()
                    .resolver(host -> {
                        entered.countDown();
                        AppFixtureSupport.awaitRelease(hold);
                        return new InetAddress[] {InetAddress.getLoopbackAddress()};
                    })
                    .build();
            final NioConnectAttempt attempt = client.connectAttempt(InetSocketAddress.createUnresolved("slow-host", 9));
            final boolean resolverEntered = entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            final boolean cancelled = attempt.cancel();

            final PreparationFailure failure = failureOf(attempt.result().toCompletableFuture());
            AppFixtureSupport.get(attempt.transportReleased());
            final long connections =
                    client.resourceUsage(Resource.TOTAL_CONNECTIONS).current();
            final long resolveTasksHeld =
                    client.resourceUsage(Resource.RESOLVE_TASKS).current();
            hold.countDown();
            awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
            assertThat(new Object[] {
                        resolverEntered,
                        cancelled,
                        failure.cause().getClass(),
                        connections,
                        resolveTasksHeld,
                        client.resourceUsage(Resource.RESOLVE_TASKS).current()
                    })
                    .containsExactly(true, true, ConnectionAttemptCancelledException.class, 0L, 1L, 0L);
        }
    }

    @Nested
    class PreparationReservationTests {
        @Test
        void anExecutorThatRejectsTheResolutionFailsTheConnectionStageAndReturnsTheSlot()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandClient client = fixture.clientBuilder().build();
            fixture.execution().rejectAll();

            final PreparationFailure failure =
                    failureOf(client.connect(InetSocketAddress.createUnresolved("localhost", 9))
                            .toCompletableFuture());

            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause().getClass(),
                        client.resourceUsage(Resource.RESOLVE_TASKS).current()
                    })
                    .containsExactly(PreparationStage.CONNECTION, RejectedExecutionException.class, 0L);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }

        @Test
        void anExecutorThatThrowsOneSharedRejectionStillFailsTheConnection()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final RejectedExecutionException shared = new RejectedExecutionException("실행기가 멈췄다");
            final AtomicReference<Executor> active =
                    new AtomicReference<>(fixture.execution().application());
            final NioStrandClient client = fixture.clientBuilder()
                    .executor(task -> Objects.requireNonNull(active.get()).execute(task))
                    .build();
            active.set(task -> FailingCallbacks.failWith(shared));

            final PreparationFailure failure =
                    failureOf(client.connect(InetSocketAddress.createUnresolved("localhost", 9))
                            .toCompletableFuture());

            assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            assertThat(failure.cause()).isSameAs(shared);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }

        @Test
        void theClientReservesPreparationBytesBeforeResolvingAndReturnsThemWhenTheConnectionEnds()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandServer app = accepting(server).handler(request -> {}).build();
            final Listener listener = listen(app);
            final byte[] secret = "client-secret".getBytes(StandardCharsets.UTF_8);
            final NioStrandClient client = clientFixture
                    .clientBuilder()
                    .credentials(Credentials.of(AUTH_SCHEME, secret))
                    .build();

            final NioStrandConnection connection =
                    AppFixtureSupport.get(client.connect(AppFixtureSupport.loopback(listener)));

            assertThat(client.resourceUsage(Resource.PREPARATION_BYTES).highWater())
                    .isGreaterThanOrEqualTo(secret.length);
            connection.abort();
            AppFixtureSupport.get(connection.closed().toCompletionStage(clientFixture.pool));
            awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
        }

        @Test
        void aClientWithoutEnoughPreparationBytesFailsLocallyAndReservesNothing()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(new AppFixture.Builder()
                    .connection(settings -> settings.preparationBytes(4))
                    .preparation(settings -> settings.ownerBytes(4))
                    .plain());
            final NioStrandClient client = fixture.clientBuilder()
                    .credentials(
                            Credentials.of(AUTH_SCHEME, "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                    .build();

            final PreparationFailure failure =
                    failureOf(client.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9))
                            .toCompletableFuture());

            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause().getClass(),
                        resourceExhaustionOf(failure).resource(),
                        client.resourceUsage(Resource.PREPARATION_BYTES).current(),
                        client.resourceUsage(Resource.TOTAL_CONNECTIONS).current(),
                        client.resourceUsage(Resource.PREPARING_CONNECTIONS).current()
                    })
                    .containsExactly(
                            PreparationStage.CONNECTION,
                            ResourceExhaustedException.class,
                            Resource.PREPARATION_BYTES,
                            0L,
                            0L,
                            0L);
        }

        @Test
        void theServerReservesTheCredentialBytesBeforeCopyingThemAndReturnsThemWhenTheVerifierReturns()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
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
                    .credentials(Credentials.of(AUTH_SCHEME, secret))
                    .build();
            final CompletableFuture<NioStrandConnection> attempt =
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();
            final boolean authEntered = entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

            final long bytesWhileHeld =
                    app.resourceUsage(Resource.PREPARATION_BYTES).current();
            hold.countDown();
            AppFixtureSupport.get(attempt).abort();
            awaitTrue(() -> app.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
            assertThat(new Object[] {
                        authEntered,
                        bytesWhileHeld,
                        app.resourceUsage(Resource.PREPARATION_BYTES).current()
                    })
                    .containsExactly(true, (long) secret.length + AUTH_SCHEME.length(), 0L);
        }

        @Test
        void theServerRefusesPreparationWhenTheCredentialBytesDoNotFit()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(new AppFixture.Builder()
                    .connection(settings -> settings.preparationBytes(4))
                    .preparation(settings -> settings.ownerBytes(4))
                    .plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final CompletableFuture<PreparationFailure> failures = new CompletableFuture<>();
            final AtomicInteger verified = new AtomicInteger();
            final NioStrandServer app = server.serverBuilder()
                    .authenticate(credentials -> {
                        verified.incrementAndGet();
                        return AuthenticationResult.accepted("p");
                    })
                    .handler(request -> {})
                    .onConnectionFailure(failures::complete)
                    .build();
            final Listener listener = listen(app);
            final NioStrandClient client = clientFixture
                    .clientBuilder()
                    .credentials(
                            Credentials.of(AUTH_SCHEME, "far-too-long-for-four-bytes".getBytes(StandardCharsets.UTF_8)))
                    .build();
            final CompletableFuture<NioStrandConnection> attempt =
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture();

            final PreparationFailure failure = failures.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

            failureOf(attempt);
            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause().getClass(),
                        resourceExhaustionOf(failure).resource(),
                        verified.get(),
                        app.resourceUsage(Resource.AUTHENTICATION_TASKS).current()
                    })
                    .containsExactly(
                            PreparationStage.AUTHENTICATION,
                            ResourceExhaustedException.class,
                            Resource.PREPARATION_BYTES,
                            0,
                            0L);
        }

        @Test
        void whenTheExecutorRejectsTheNotificationTheStageFailsAndReleasesTheConnection()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandServer app = accepting(server).handler(request -> {}).build();
            final Listener listener = listen(app);
            final NioStrandClient client = clientFixture.clientBuilder().build();
            clientFixture.execution().rejectAll();

            final PreparationFailure failure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());

            assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);

            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
        }
    }

    @Nested
    class ReadyNotificationAndResolverTests {
        @Test
        void aPeerRequestCoalescedWithTheAuthAckInOneReadNeverReachesTheClientHandlerAfterTheRejectedNotification()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final AtomicInteger handled = new AtomicInteger();
            try (CoalescingPeer peer = new CoalescingPeer(AppFixture.TYPE)) {
                final NioStrandClient client = clientFixture
                        .clientBuilder()
                        .handler(request -> {
                            handled.incrementAndGet();
                            request.respond(Status.OK, new byte[0]);
                        })
                        .build();
                clientFixture.execution().rejectReadyNotification();
                final InetSocketAddress addr = peer.address();

                final PreparationFailure failure =
                        failureOf(client.connect(addr).toCompletableFuture());
                awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
                assertThat(new Object[] {
                            failure.cause().getClass(),
                            handled.get(),
                            client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()
                        })
                        .containsExactly(RejectedExecutionException.class, 0, 0L);
            }
        }

        @Test
        void aPeerRequestArrivingAfterTheRejectedReadyNotificationNeverReachesTheClientHandler()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final AtomicInteger handled = new AtomicInteger();
            final CountDownLatch stop = new CountDownLatch(1);
            final Request peerRequest = Request.of(AppFixture.TYPE, new byte[0]);
            final NioStrandServer app = accepting(server)
                    .handlerFactory(connection -> {
                        server.execution().execute(() -> {
                            AppFixtureSupport.repeatUntilStopped(stop, () -> connection.request(peerRequest));
                        });
                        return PreparedHandler.of(request -> {});
                    })
                    .build();
            final Listener listener = listen(app);
            closeables.track(stop::countDown);
            final NioStrandClient client = clientFixture
                    .clientBuilder()
                    .handler(request -> {
                        handled.incrementAndGet();
                        request.respond(Status.OK, new byte[0]);
                    })
                    .build();
            clientFixture.execution().rejectReadyNotification();

            final PreparationFailure failure = failureOf(
                    client.connect(AppFixtureSupport.loopback(listener)).toCompletableFuture());
            stop.countDown();

            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            assertThat(new Object[] {
                        failure.cause().getClass(),
                        handled.get(),
                        client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()
                    })
                    .containsExactly(RejectedExecutionException.class, 0, 0L);
        }

        @Test
        void aServerWhoseExecutorRejectsTheReadyNotificationKeepsTheConnection()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture server = closeables.track(AppFixtureFactory.plain());
            final AppFixture clientFixture = closeables.track(AppFixtureFactory.plain());
            final NioStrandServer app = accepting(server)
                    .handlerFactory(
                            connection -> PreparedHandler.of(request -> request.respond(Status.OK, new byte[0])))
                    .build();
            final Listener listener = listen(app);

            server.execution().rejectNumber(4);

            final NioStrandConnection connection = AppFixtureSupport.get(
                    clientFixture.clientBuilder().build().connect(AppFixtureSupport.loopback(listener)));

            assertThat(clientFixture
                            .requestWhenServed(connection, Request.of(AppFixture.TYPE, new byte[0]))
                            .status())
                    .isEqualTo(Status.OK);
            connection.abort();
        }

        @Test
        void aResolverThatThrowsFailsTheConnectionStageWithThatCauseAndReturnsTheSlot()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final AppFixture fixture = closeables.track(AppFixtureFactory.plain());
            final IllegalStateException boom = new IllegalStateException("resolver bug");
            final NioStrandClient client = fixture.clientBuilder()
                    .resolver(host -> FailingCallbacks.failWith(boom))
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connect(InetSocketAddress.createUnresolved("h", 9)).toCompletableFuture());

            awaitTrue(() -> client.resourceUsage(Resource.RESOLVE_TASKS).current() == 0);
            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause(),
                        client.resourceUsage(Resource.RESOLVE_TASKS).current()
                    })
                    .containsExactly(PreparationStage.CONNECTION, boom, 0L);
        }

        @Test
        void resolvedAddressesAreReservedAsPreparationBytesBeforeTheyAreKept()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {

            final AppFixture fixture = closeables.track(new AppFixture.Builder()
                    .connection(settings -> settings.preparationBytes(4))
                    .preparation(settings -> settings.ownerBytes(4))
                    .plain());
            final NioStrandClient client = fixture.clientBuilder()
                    .resolver(host -> new InetAddress[] {InetAddress.getLoopbackAddress()})
                    .build();

            final PreparationFailure failure = failureOf(
                    client.connect(InetSocketAddress.createUnresolved("h", 9)).toCompletableFuture());

            awaitTrue(() -> client.resourceUsage(Resource.PREPARATION_BYTES).current() == 0);
            awaitTrue(() -> client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() == 0);
            assertThat(new Object[] {
                        failure.stage(),
                        failure.cause().getClass(),
                        resourceExhaustionOf(failure).resource(),
                        client.resourceUsage(Resource.PREPARATION_BYTES).current(),
                        client.resourceUsage(Resource.TOTAL_CONNECTIONS).current()
                    })
                    .containsExactly(
                            PreparationStage.CONNECTION,
                            ResourceExhaustedException.class,
                            Resource.PREPARATION_BYTES,
                            0L,
                            0L);
        }
    }
}
