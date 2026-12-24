package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandReservationMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void respondingToARequestThePeerAlreadyCancelledReportsRequestEnded()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NettyStrandServer app =
                AppSupport.acceptingServer(server).handler(seen::add).build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, AppSupport.bytes("first")));
        final IncomingRequest cancelled = seen.poll(15, TimeUnit.SECONDS);
        first.cancel();
        connection.request(Request.of(TYPE, AppSupport.bytes("second")));
        AppSupport.awaitTrue(() -> !seen.isEmpty());

        final ResponseAcceptance acceptance = server.result(cancelled.respond(Status.OK, AppSupport.bytes("late")));

        assertSoftly(softly -> {
            softly.assertThat(acceptance.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
            softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                    .isEqualTo(1);
        });
    }

    @Test
    void invalidStatusIsRejectedImmediately() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(seen::complete).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        connection.request(Request.of(TYPE, AppSupport.bytes("q")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        assertSoftly(softly -> {
            softly.assertThatCode(() -> request.respond(256, new byte[0])).isInstanceOf(IllegalArgumentException.class);
            softly.assertThatCode(() -> request.respond(-1, new byte[0])).isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void observationsThatCannotBeRegisteredFailWithoutChangingTheRetainedResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().observations(1, 64).plain());
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("slow")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation first = handle.result().observe(result -> AppSupport.await(release));
        final Observation second = handle.result().observe(result -> {});

        handle.cancel();
        AppSupport.awaitTrue(() -> handle.result().isDone());
        final int retainedStatus = handle.result().resultNow().status();
        final boolean firstWasPending = !first.isDone();
        release.countDown();
        AppSupport.awaitTrue(first::isDone);
        assertSoftly(softly -> {
            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
            softly.assertThat(retainedStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(firstWasPending).isTrue();
            softly.assertThat(first.failureNow()).isEmpty();
        });
    }

    @Test
    void aSlowObserverDelaysOnlyItselfBehindTheConnectionSerialLaneNeverTheResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final CountDownLatch handlerEntered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = AppSupport.acceptingServer(fixture)
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandConnection connection = AppFixture.get(fixture.clientBuilder()
                .handler(request -> {
                    handlerEntered.countDown();
                    release.await();
                    request.respond(Status.OK, new byte[0]);
                })
                .build()
                .connect(AppSupport.loopback(listener)));
        accepted.get(15, TimeUnit.SECONDS).request(Request.of(TYPE, AppSupport.bytes("hold")));
        AppSupport.awaitTrue(() -> handlerEntered.getCount() == 0);
        final AtomicInteger observed = new AtomicInteger();
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("x")));
        handle.result().observe(result -> observed.incrementAndGet());

        AppSupport.awaitTrue(() -> handle.result().isDone());

        final int resultStatus = handle.result().resultNow().status();
        final boolean observerPending = observed.get() == 0;
        release.countDown();
        AppSupport.awaitTrue(() -> observed.get() == 1);
        assertSoftly(softly -> {
            softly.assertThat(resultStatus).isEqualTo(Status.OK);
            softly.assertThat(observerPending).isTrue();
        });
    }

    @Test
    void whenTheAppExecutorRejectsEverythingAfterConnectResultsAreRetainedAndOnlyObservationsFail()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        clientFixture.applicationExecutor().rejectTasks();
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("x")));
        AppSupport.awaitTrue(() -> handle.result().isDone());
        final Observation rejected = handle.result().observe(result -> {});
        final int retainedStatus = handle.result().resultNow().status();

        connection.abort();
        AppSupport.awaitTrue(() -> connection.closed().isDone());
        assertSoftly(softly -> {
            softly.assertThat(retainedStatus).isEqualTo(Status.OK);
            softly.assertThat(rejected.isDone()).isTrue();
            softly.assertThat(rejected.failureNow()).get().isInstanceOf(RejectedExecutionException.class);
            softly.assertThat(connection.closed().resultNow()).isNotNull();
        });
    }

    @Test
    void anExecutorThatRejectsTheAuthenticationTaskFailsThePreparationAtThatStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        server.applicationExecutor().rejectTaskNumber(2);

        final CompletableFuture<NettyStrandConnection> stage =
                AppSupport.completionOf(clientFixture.clientBuilder().build().connect(AppSupport.loopback(listener)));

        final PreparationFailure failure = NettyStrandReservationSupport.requireFailure(
                failures.poll(15, TimeUnit.SECONDS), "authentication failure not reported");
        assertSoftly(softly -> {
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
            softly.assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
            softly.assertThat(app.resourceUsage(Resource.AUTHENTICATION_TASKS).current())
                    .isZero();
        });
        stage.cancel(true);
    }

    @Test
    void anExecutorThatRejectsTheFactoryTaskFailsThePreparationAtTheFactoryStage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(c -> {
                    server.applicationExecutor().rejectNextTask();
                    return AuthenticationResult.accepted("p");
                })
                .handlerFactory(connection -> PreparedHandler.of(request -> {}))
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);

        PreparationFailure failure = null;
        for (int attempt = 0; attempt < 50 && failure == null; attempt++) {
            AppFixture.get(clientFixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
            failure = failures.poll(500, TimeUnit.MILLISECONDS);
        }
        final PreparationFailure reportedFailure = NettyStrandReservationSupport.awaitFailure(
                failure,
                failures,
                "factory failure not reported: " + server.applicationExecutor().journal());
        assertSoftly(softly -> {
            softly.assertThat(reportedFailure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
            softly.assertThat(reportedFailure.cause()).isInstanceOf(RejectedExecutionException.class);
            softly.assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current())
                    .isZero();
        });
    }

    @Test
    void preparationTaskSlotsBoundBlockedAuthenticationsAndFactories()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().preparationTasks(1, 1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        AppSupport.awaitTrue(
                () -> app.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        final PreparationFailure failure = NettyStrandReservationSupport.requireFailure(
                failures.poll(15, TimeUnit.SECONDS), "authentication slot failure not reported");
        hold.countDown();
        AppFixture.get(first).abort();
        second.cancel(true);
        assertSoftly(softly -> {
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            NettyStrandReservationSupport.verifyExhaustedResource(softly, failure, Resource.AUTHENTICATION_TASKS);
        });
    }

    @Test
    void factoryTaskSlotsBoundBlockedFactories() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().preparationTasks(2, 1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handlerFactory(connection -> {
                    hold.await();
                    return PreparedHandler.of(request -> {});
                })
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        AppSupport.awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 1);

        final NettyStrandConnection second = AppFixture.get(client.connect(AppSupport.loopback(listener)));
        final PreparationFailure failure = NettyStrandReservationSupport.requireFailure(
                failures.poll(15, TimeUnit.SECONDS), "factory slot failure not reported");
        hold.countDown();
        first.abort();
        second.abort();
        assertSoftly(softly -> {
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        });
    }

    @Test
    void preparingConnectionSlotsAreCountedSeparatelyFromTotalConnections()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server =
                closeables.track(new AppFixture.LimitSpec().preparing(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(credentials -> {
                    hold.await();
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        AppSupport.awaitTrue(
                () -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
        final PreparationFailure failure = NettyStrandReservationSupport.requireFailure(
                failures.poll(15, TimeUnit.SECONDS), "preparing connection limit failure not reported");
        hold.countDown();
        AppFixture.get(first).abort();
        AppSupport.awaitTrue(
                () -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        assertSoftly(softly -> {
            softly.assertThatCode(() -> second.get(15, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            NettyStrandReservationSupport.verifyExhaustedResource(softly, failure, Resource.PREPARING_CONNECTIONS);
        });
    }
}
