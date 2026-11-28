package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.Assertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandReservationTest {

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

    private static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    @Test
    void aFirstRequestSentRightAfterConnectingIsHeldUntilTheHandlerFactoryFinishes() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch factoryStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final NettyStrandServer app = acceptingServer(server)
                .handlerFactory(connection -> {
                    factoryStarted.countDown();
                    release.await();
                    return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        assertThat(factoryStarted.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();

        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("a")));
        Thread.sleep(200);
        assertThat(handle.result().isDone()).isFalse();
        release.countDown();

        assertThat(clientFixture.result(handle.result()).status()).isEqualTo(Status.OK);
    }

    @Test
    void aRequestHeldDuringPreparationIsRefusedAsNotProcessedWhenTheFactoryFails() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch release = new CountDownLatch(1);
        final NettyStrandServer app = acceptingServer(server)
                .handlerFactory(connection -> {
                    release.await();
                    throw new IllegalStateException("팩터리 실패");
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("a")));
        Thread.sleep(200);
        release.countDown();
        final RequestResult result = clientFixture.result(handle.result());

        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
    }

    @Test
    void receivedRequestsBeyondTheOwnerLimitAreRefusedBeforeAnyHandlerStarts() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerIncoming(2, 1 << 20).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger started = new AtomicInteger();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> started.incrementAndGet())
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("a")));
        connection.request(Request.of(TYPE, bytes("b")));
        awaitTrue(() -> started.get() == 2);

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("c"))).result());

        assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(started.get()).isEqualTo(2);
        assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections()).isEqualTo(1);
        assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current()).isEqualTo(2);
    }

    @Test
    void receivedBytesBeyondTheOwnerLimitAreRefusedAndTheCountReservationIsReturned() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerIncoming(8, 4).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("12345"))).result());
        final RequestResult accepted = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("1234"))).result());

        assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(accepted.status()).isEqualTo(Status.OK);
        assertThat(app.resourceUsage(Resource.INCOMING_BYTES).rejections()).isEqualTo(1);
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0
                && app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current()).isZero();
    }

    @Test
    void handlerTaskSlotsAreReservedBeforeTheHandlerStartsAndReturnedWhenItReturns() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerHandlerTasks(1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {
                    started.incrementAndGet();
                    hold.await();
                    request.respond(Status.OK, new byte[0]);
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, bytes("a")));
        awaitTrue(() -> started.get() == 1);

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("b"))).result());
        hold.countDown();

        assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(clientFixture.result(first.result()).status()).isEqualTo(Status.OK);
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections()).isEqualTo(1);
    }

    @Test
    void anExecutorThatRejectsTheHandlerTaskRefusesTheRequestAndReturnsEveryReservation() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final AtomicInteger started = new AtomicInteger();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> started.incrementAndGet())
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        server.executor.rejecting = true;

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("a"))).result());

        assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(started.get()).isZero();
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
        assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current()).isZero();
        assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current()).isZero();
    }

    @Test
    void outgoingBytesBeyondTheOwnerLimitFailLocallyAndReturnTheCountReservation() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().ownerOutgoingBytes(10).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[11])).result());

        assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isZero();
        assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).rejections()).isEqualTo(1);
    }

    @Test
    void aRequestLargerThanTheNegotiatedFrameSizeFailsLocallyWithoutSendingAnything() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).maxFrameSize(16384).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[20000])).result());

        assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
        assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        assertThat(rejected.resource()).hasValue(Resource.PEER_FRAME_SIZE);
        assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current()).isZero();
        assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).current()).isZero();
    }

    @Test
    void aResponseWithoutEnoughReservationKeepsNeitherTheBodyNorTheRightToRespond() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerResponseBytes(4).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer app =
                acceptingServer(server).handler(seen::complete).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance tooBig = server.result(request.respond(Status.OK, bytes("12345")));
        final ResponseAcceptance retried = server.result(request.respond(Status.OK, bytes("1234")));
        final ResponseAcceptance again = server.result(request.respond(Status.OK, bytes("12")));

        assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        assertThat(tooBig.resource()).hasValue(Resource.RESPONSE_BYTES);
        assertThat(retried.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        assertThat(again.kind()).isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
        assertThat(clientFixture.result(handle.result()).payload()).isEqualTo(bytes("1234"));
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (app.resourceUsage(Resource.RESPONSE_BYTES).current() != 0 && System.nanoTime() < limit) {
            Thread.sleep(5);
        }
        assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current()).isZero();
    }

    @Test
    void aResponseLargerThanThePeerFrameSizeIsReportedAndDoesNotConsumeTheRightToRespond() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer app =
                acceptingServer(server).handler(seen::complete).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection = AppFixture.get(
                clientFixture.clientBuilder().maxFrameSize(16384).build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance tooBig = server.result(request.respond(Status.OK, new byte[20000]));
        final ResponseAcceptance small = server.result(request.respond(Status.OK, bytes("ok")));

        assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        assertThat(tooBig.resource()).hasValue(Resource.PEER_FRAME_SIZE);
        assertThat(small.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
    }

    @Test
    void respondingToARequestThePeerAlreadyCancelledReportsRequestEnded() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server).handler(seen::add).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, bytes("first")));
        final IncomingRequest cancelled = seen.poll(15, TimeUnit.SECONDS);
        first.cancel();
        connection.request(Request.of(TYPE, bytes("second")));
        assertThat(seen.poll(15, TimeUnit.SECONDS)).isNotNull();

        final ResponseAcceptance acceptance = server.result(cancelled.respond(Status.OK, bytes("late")));

        assertThat(acceptance.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current()).isEqualTo(1);
    }

    @Test
    void invalidStatusIsRejectedImmediately() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer server =
                acceptingServer(fixture).handler(seen::complete).build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        Assertions.assertThatThrownBy(() -> request.respond(256, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> request.respond(-1, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void observationsThatCannotBeRegisteredFailWithoutChangingTheRetainedResult() throws Exception {
        final AppFixture fixture =
                track(new AppFixture.Spec().observations(1, 64).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation first = handle.result().observe(result -> await(release));
        final Observation second = handle.result().observe(result -> {});

        assertThat(second.isDone()).isTrue();
        assertThat(second.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        handle.cancel();
        awaitTrue(() -> handle.result().isDone());
        assertThat(handle.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        assertThat(first.isDone()).isFalse();
        release.countDown();
        awaitTrue(first::isDone);
        assertThat(first.failureNow()).isEmpty();
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aSlowObserverDelaysOnlyItselfBehindTheConnectionSerialLaneNeverTheResult() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final CountDownLatch handlerEntered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer server = acceptingServer(fixture)
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, new byte[0]));
                })
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection = AppFixture.get(fixture.clientBuilder()
                .handler(request -> {
                    handlerEntered.countDown();
                    release.await();
                    request.respond(Status.OK, new byte[0]);
                })
                .build()
                .connect(AppFixture.loopback(listener)));
        accepted.get(15, TimeUnit.SECONDS).request(Request.of(TYPE, bytes("hold")));
        assertThat(handlerEntered.await(15, TimeUnit.SECONDS)).isTrue();
        final AtomicInteger observed = new AtomicInteger();
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        handle.result().observe(result -> observed.incrementAndGet());

        awaitTrue(() -> handle.result().isDone());

        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        assertThat(observed.get()).isZero();
        release.countDown();
        awaitTrue(() -> observed.get() == 1);
    }

    @Test
    void whenTheAppExecutorRejectsEverythingAfterConnectResultsAreRetainedAndOnlyObservationsFail() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        clientFixture.executor.rejecting = true;
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        awaitTrue(() -> handle.result().isDone());
        final Observation rejected = handle.result().observe(result -> {});

        assertThat(handle.result().resultNow().status()).isEqualTo(Status.OK);
        assertThat(rejected.isDone()).isTrue();
        assertThat(rejected.failureNow()).get().isInstanceOf(RejectedExecutionException.class);
        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
        assertThat(connection.closed().resultNow()).isNotNull();
    }

    @Test
    void anExecutorThatRejectsTheAuthenticationTaskFailsThePreparationAtThatStage() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        server.executor.rejectTaskNumber(2);

        final CompletableFuture<NettyStrandConnection> stage =
                AppFixture.cf(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);
        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        assertThat(app.resourceUsage(Resource.AUTHENTICATION_TASKS).current()).isZero();
        stage.cancel(true);
    }

    @Test
    void anExecutorThatRejectsTheFactoryTaskFailsThePreparationAtTheFactoryStage() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = server.serverBuilder()
                .authenticate(c -> {
                    server.executor.rejectNextTask();
                    return AuthenticationResult.accepted("p");
                })
                .handlerFactory(connection -> PreparedHandler.of(request -> {}))
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);

        PreparationFailure failure = null;
        for (int attempt = 0; attempt < 50 && failure == null; attempt++) {
            AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
            failure = failures.poll(500, TimeUnit.MILLISECONDS);
        }
        if (failure == null) {
            failure = failures.poll(15, TimeUnit.SECONDS);
        }

        assertThat(failure).as("실행기가 받은 작업:\n" + server.executor.journal()).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        assertThat(failure.cause()).isInstanceOf(RejectedExecutionException.class);
        assertThat(app.resourceUsage(Resource.FACTORY_TASKS).current()).isZero();
    }

    @Test
    void preparationTaskSlotsBoundBlockedAuthenticationsAndFactories() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().preparationTasks(1, 1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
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
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        awaitTrue(() -> app.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.AUTHENTICATION_TASKS);
        hold.countDown();
        AppFixture.get(first).abort();
        second.cancel(true);
    }

    @Test
    void factoryTaskSlotsBoundBlockedFactories() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().preparationTasks(2, 1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handlerFactory(connection -> {
                    hold.await();
                    return PreparedHandler.of(request -> {});
                })
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        awaitTrue(() -> app.resourceUsage(Resource.FACTORY_TASKS).current() == 1);

        final NettyStrandConnection second = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        assertThat(failure.stage()).isEqualTo(PreparationStage.HANDLER_FACTORY);
        assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
        hold.countDown();
        first.abort();
        second.abort();
    }

    @Test
    void preparingConnectionSlotsAreCountedSeparatelyFromTotalConnections() throws Exception {
        final AppFixture server = track(new AppFixture.Spec().preparing(1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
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
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        awaitTrue(() -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        Assertions.assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.PREPARING_CONNECTIONS);
        hold.countDown();
        AppFixture.get(first).abort();
        awaitTrue(() -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
    }

    @Test
    void requiredProgressSpaceIsReservedFromTheOwnerBudgetAndRefusesTheConnectionWhenItIsShort() throws Exception {
        final AppFixture server =
                track(new AppFixture.Spec().ownerProgressConnections(1).plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        assertThat(failure).isNotNull();
        Assertions.assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
        assertThat(((ResourceExhaustedException) failure.cause()).resource()).isEqualTo(Resource.FRAME_ASSEMBLY_BYTES);
        assertThat(app.resourceUsage(Resource.TOTAL_CONNECTIONS).current()).isEqualTo(1);
        assertThat(app.resourceUsage(Resource.PREPARING_CONNECTIONS).current()).isIn(0L, 1L);
        first.abort();
    }

    @Test
    void theClientRefusesToStartAnAttemptWhenItsOwnConnectionSlotsAreUsed() throws Exception {
        final AppFixture fixture = track(new AppFixture.Spec().connections(1).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.cf(client.connect(AppFixture.loopback(listener)));

        Assertions.assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                .hasRootCauseInstanceOf(ResourceExhaustedException.class);
        first.abort();
    }

    @Test
    void aHugeRequestDeadlineBehavesLikeNoDeadlineWithoutOverflow() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, bytes("ok")))
                .build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        final RequestResult seconds = fixture.result(connection
                .request(Request.of(TYPE, bytes("a")), RequestOptions.deadlineAfter(Duration.ofSeconds(Long.MAX_VALUE)))
                .result());
        final RequestResult nanos = fixture.result(connection
                .request(Request.of(TYPE, bytes("b")), RequestOptions.deadlineAfter(Duration.ofNanos(Long.MAX_VALUE)))
                .result());

        assertThat(seconds.status()).isEqualTo(Status.OK);
        assertThat(nanos.status()).isEqualTo(Status.OK);
    }

    @Test
    void anUnresolvedLoopbackNameIsResolvedInsideTheResolveSlot() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(InetSocketAddress.createUnresolved(
                "localhost", ((InetSocketAddress) listener.localAddress()).getPort())));

        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).highWater()).isEqualTo(1);
        assertThat(client.resourceUsage(Resource.RESOLVE_TASKS).current()).isZero();
        connection.abort();
    }

    @Test
    void closingTheListenerStopsNewConnectionsButKeepsTheRegisteredOne() throws Exception {
        final AppFixture fixture = track(AppFixture.plain());
        final NettyStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection kept = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        listener.close();

        awaitTrue(() -> {
            final CompletableFuture<NettyStrandConnection> attempt =
                    AppFixture.cf(client.connect(AppFixture.loopback(listener)));
            try {
                attempt.get(15, TimeUnit.SECONDS).abort();
                return false;
            } catch (ExecutionException e) {
                return e.getCause() instanceof PreparationFailedException;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        final RequestResult result = fixture.result(
                kept.request(Request.of(AppFixture.TYPE, new byte[] {1})).result());
        assertThat(result.status()).isEqualTo(Status.OK);
        kept.abort();
    }

    @Test
    void requestsQueuedBehindASlowHandlerAreNotStartedOnceTheConnectionHasEnded() throws Exception {
        final AppFixture server = track(AppFixture.plain());
        final AppFixture clientFixture = track(AppFixture.plain());
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final NettyStrandServer app = acceptingServer(server)
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> {
                        started.incrementAndGet();
                        firstEntered.countDown();
                        release.await();
                    });
                })
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        clientFixture.requestWhenServed(connection, Request.of(TYPE, bytes("probe")), true);
        connection.request(Request.of(TYPE, bytes("b")));
        connection.request(Request.of(TYPE, bytes("c")));
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 3);

        connection.abort();
        server.result(accepted.get(15, TimeUnit.SECONDS).closed());
        release.countDown();

        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        assertThat(started.get()).isEqualTo(1);
    }
}
