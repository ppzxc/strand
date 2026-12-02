package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandReservationTest {

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private Listener listen(final NettyStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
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

    private static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    @Test
    void aFirstRequestSentRightAfterConnectingIsHeldUntilTheHandlerFactoryFinishes()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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
        awaitTrue(() -> factoryStarted.getCount() == 0);

        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("a")));
        Thread.sleep(200);
        final boolean resultWasPending = !handle.result().isDone();
        release.countDown();
        final int resultStatus = clientFixture.result(handle.result()).status();

        assertSoftly(softly -> {
            softly.assertThat(resultWasPending).isTrue();
            softly.assertThat(resultStatus).isEqualTo(Status.OK);
        });
    }

    @Test
    void aRequestHeldDuringPreparationIsRefusedAsNotProcessedWhenTheFactoryFails()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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

        assertSoftly(softly -> {
            softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        });
    }

    @Test
    void receivedRequestsBeyondTheOwnerLimitAreRefusedBeforeAnyHandlerStarts()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerIncoming(2, 1 << 20).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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

        assertSoftly(softly -> {
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(started.get()).isEqualTo(2);
            softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections())
                    .isEqualTo(1);
            softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                    .isEqualTo(2);
        });
    }

    @Test
    void receivedBytesBeyondTheOwnerLimitAreRefusedAndTheCountReservationIsReturned()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server =
                closeables.track(new AppFixture.LimitSpec().ownerIncoming(8, 4).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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

        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0
                && app.resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        assertSoftly(softly -> {
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(accepted.status()).isEqualTo(Status.OK);
            softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).rejections())
                    .isEqualTo(1);
            softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current())
                    .isZero();
        });
    }

    @Test
    void handlerTaskSlotsAreReservedBeforeTheHandlerStartsAndReturnedWhenItReturns()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server =
                closeables.track(new AppFixture.LimitSpec().ownerHandlerTasks(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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

        final int firstStatus = clientFixture.result(first.result()).status();
        awaitTrue(() -> app.resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        assertSoftly(softly -> {
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(firstStatus).isEqualTo(Status.OK);
            softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections())
                    .isEqualTo(1);
        });
    }

    @Test
    void anExecutorThatRejectsTheHandlerTaskRefusesTheRequestAndReturnsEveryReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final AtomicInteger started = new AtomicInteger();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> started.incrementAndGet())
                .build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        server.rejectExecutorTasks();

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, bytes("a"))).result());

        final int tasksStarted = started.get();
        awaitTrue(() -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
        assertSoftly(softly -> {
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(tasksStarted).isZero();
            softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).current())
                    .isZero();
            softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current())
                    .isZero();
        });
    }

    @Test
    void outgoingBytesBeyondTheOwnerLimitFailLocallyAndReturnTheCountReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(
                new AppFixture.LimitSpec().ownerOutgoingBytes(10).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[11])).result());

        assertSoftly(softly -> {
            softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rejected.resource()).hasValue(Resource.OUTGOING_BYTES);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).rejections())
                    .isEqualTo(1);
        });
    }

    @Test
    void aRequestLargerThanTheNegotiatedFrameSizeFailsLocallyWithoutSendingAnything()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).maxFrameSize(16_384).handler(r -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final RequestResult rejected = fixture.result(
                connection.request(Request.of(TYPE, new byte[20_000])).result());

        assertSoftly(softly -> {
            softly.assertThat(rejected.status()).isEqualTo(Status.RESOURCE_EXHAUSTED);
            softly.assertThat(rejected.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
            softly.assertThat(rejected.resource()).hasValue(Resource.PEER_FRAME_SIZE);
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                    .isZero();
            softly.assertThat(client.resourceUsage(Resource.OUTGOING_BYTES).current())
                    .isZero();
        });
    }

    @Test
    void aResponseWithoutEnoughReservationKeepsNeitherTheBodyNorTheRightToRespond()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerResponseBytes(4).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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
        final byte[] response = clientFixture.result(handle.result()).payload();
        awaitTrue(() -> app.resourceUsage(Resource.RESPONSE_BYTES).current() == 0);

        assertSoftly(softly -> {
            softly.assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(tooBig.resource()).hasValue(Resource.RESPONSE_BYTES);
            softly.assertThat(retried.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(again.kind()).isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
            softly.assertThat(response).isEqualTo(bytes("1234"));
            softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current())
                    .isZero();
        });
    }

    @Test
    void aResponseLargerThanThePeerFrameSizeIsReportedAndDoesNotConsumeTheRightToRespond()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer app =
                acceptingServer(server).handler(seen::complete).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection = AppFixture.get(
                clientFixture.clientBuilder().maxFrameSize(16_384).build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("q")));
        final IncomingRequest request = seen.get(15, TimeUnit.SECONDS);

        final ResponseAcceptance tooBig = server.result(request.respond(Status.OK, new byte[20_000]));
        final ResponseAcceptance small = server.result(request.respond(Status.OK, bytes("ok")));

        assertSoftly(softly -> {
            softly.assertThat(tooBig.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(tooBig.resource()).hasValue(Resource.PEER_FRAME_SIZE);
            softly.assertThat(small.kind()).isEqualTo(AcceptanceKind.ACCEPTED);
        });
    }

    @Test
    void respondingToARequestThePeerAlreadyCancelledReportsRequestEnded()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server).handler(seen::add).build();
        final Listener listener = listen(app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, bytes("first")));
        final IncomingRequest cancelled = seen.poll(15, TimeUnit.SECONDS);
        first.cancel();
        connection.request(Request.of(TYPE, bytes("second")));
        awaitTrue(() -> !seen.isEmpty());

        final ResponseAcceptance acceptance = server.result(cancelled.respond(Status.OK, bytes("late")));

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
                acceptingServer(fixture).handler(seen::complete).build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, bytes("q")));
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
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("slow")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation first = handle.result().observe(result -> await(release));
        final Observation second = handle.result().observe(result -> {});

        handle.cancel();
        awaitTrue(() -> handle.result().isDone());
        final int retainedStatus = handle.result().resultNow().status();
        final boolean firstWasPending = !first.isDone();
        release.countDown();
        awaitTrue(first::isDone);
        assertSoftly(softly -> {
            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
            softly.assertThat(retainedStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(firstWasPending).isTrue();
            softly.assertThat(first.failureNow()).isEmpty();
        });
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aSlowObserverDelaysOnlyItselfBehindTheConnectionSerialLaneNeverTheResult()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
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
        awaitTrue(() -> handlerEntered.getCount() == 0);
        final AtomicInteger observed = new AtomicInteger();
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        handle.result().observe(result -> observed.incrementAndGet());

        awaitTrue(() -> handle.result().isDone());

        final int resultStatus = handle.result().resultNow().status();
        final boolean observerPending = observed.get() == 0;
        release.countDown();
        awaitTrue(() -> observed.get() == 1);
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
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        clientFixture.rejectExecutorTasks();
        final RequestHandle handle = connection.request(Request.of(TYPE, bytes("x")));
        awaitTrue(() -> handle.result().isDone());
        final Observation rejected = handle.result().observe(result -> {});
        final int retainedStatus = handle.result().resultNow().status();

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());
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
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        server.rejectExecutorTaskNumber(2);

        final CompletableFuture<NettyStrandConnection> stage =
                AppFixture.completionOf(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));

        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);
        if (failure == null) {
            throw new AssertionError("authentication failure not reported");
        }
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
                    server.rejectNextExecutorTask();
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

        if (failure == null) {
            throw new AssertionError("factory failure not reported: " + server.executorJournal());
        }
        final PreparationFailure reportedFailure = failure;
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
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        awaitTrue(() -> app.resourceUsage(Resource.AUTHENTICATION_TASKS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        if (failure == null) {
            throw new AssertionError("authentication slot failure not reported");
        }
        hold.countDown();
        AppFixture.get(first).abort();
        second.cancel(true);
        assertSoftly(softly -> {
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.AUTHENTICATION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            if (failure.cause() instanceof ResourceExhaustedException) {
                softly.assertThat(((ResourceExhaustedException) failure.cause()).resource())
                        .isEqualTo(Resource.AUTHENTICATION_TASKS);
            }
        });
    }

    @Test
    void factoryTaskSlotsBoundBlockedFactories() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().preparationTasks(2, 1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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

        if (failure == null) {
            throw new AssertionError("factory slot failure not reported");
        }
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
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final CompletableFuture<NettyStrandConnection> first =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        awaitTrue(() -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 1);

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        if (failure == null) {
            throw new AssertionError("preparing connection limit failure not reported");
        }
        hold.countDown();
        AppFixture.get(first).abort();
        awaitTrue(() -> app.resourceUsage(Resource.PREPARING_CONNECTIONS).current() == 0);
        assertSoftly(softly -> {
            softly.assertThatCode(() -> second.get(15, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            if (failure.cause() instanceof ResourceExhaustedException) {
                softly.assertThat(((ResourceExhaustedException) failure.cause()).resource())
                        .isEqualTo(Resource.PREPARING_CONNECTIONS);
            }
        });
    }

    @Test
    void requiredProgressSpaceIsReservedFromTheOwnerBudgetAndRefusesTheConnectionWhenItIsShort()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerProgressConnections(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final NettyStrandServer app = acceptingServer(server)
                .handler(request -> {})
                .onConnectionFailure(failures::add)
                .build();
        final Listener listener = listen(app);
        final NettyStrandClient client = clientFixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        final PreparationFailure failure = failures.poll(15, TimeUnit.SECONDS);

        if (failure == null) {
            throw new AssertionError("progress space failure not reported");
        }
        final long totalConnections =
                app.resourceUsage(Resource.TOTAL_CONNECTIONS).current();
        final long preparingCount =
                app.resourceUsage(Resource.PREPARING_CONNECTIONS).current();
        first.abort();
        assertSoftly(softly -> {
            softly.assertThatCode(() -> second.get(15, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.CONNECTION);
            softly.assertThat(failure.cause()).isInstanceOf(ResourceExhaustedException.class);
            if (failure.cause() instanceof ResourceExhaustedException) {
                softly.assertThat(((ResourceExhaustedException) failure.cause()).resource())
                        .isEqualTo(Resource.FRAME_ASSEMBLY_BYTES);
            }
            softly.assertThat(totalConnections).isEqualTo(1);
            softly.assertThat(preparingCount).isIn(0L, 1L);
        });
    }

    @Test
    void theClientRefusesToStartAnAttemptWhenItsOwnConnectionSlotsAreUsed()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture =
                closeables.track(new AppFixture.LimitSpec().connections(1).plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection first = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        final CompletableFuture<NettyStrandConnection> second =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));

        assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS))
                .hasRootCauseInstanceOf(ResourceExhaustedException.class);
        first.abort();
    }

    @Test
    void anUnresolvedLoopbackNameIsResolvedInsideTheResolveSlot()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server =
                acceptingServer(fixture).handler(request -> {}).build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(InetSocketAddress.createUnresolved(
                "localhost", ((InetSocketAddress) listener.localAddress()).getPort())));

        final long resolveHighWater =
                client.resourceUsage(Resource.RESOLVE_TASKS).highWater();
        final long resolveCurrent = client.resourceUsage(Resource.RESOLVE_TASKS).current();
        connection.abort();
        assertSoftly(softly -> {
            softly.assertThat(resolveHighWater).isEqualTo(1);
            softly.assertThat(resolveCurrent).isZero();
        });
    }

    @Test
    void closingTheListenerStopsNewConnectionsButKeepsTheRegisteredOne()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = acceptingServer(fixture)
                .handler(request -> request.respond(Status.OK, request.payload()))
                .build();
        final Listener listener = listen(server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection kept = AppFixture.get(client.connect(AppFixture.loopback(listener)));

        listener.close();

        awaitTrue(() -> {
            final CompletableFuture<NettyStrandConnection> attempt =
                    AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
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
        final RequestResult result =
                fixture.result(kept.request(Request.of(TYPE, new byte[] {1})).result());
        assertThat(result.status()).isEqualTo(Status.OK);
        kept.abort();
    }

    @Test
    void requestsQueuedBehindASlowHandlerAreNotStartedOnceTheConnectionHasEnded()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture server = closeables.track(AppFixture.plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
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
