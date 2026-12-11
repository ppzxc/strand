package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class NettyStrandReservationTest extends NettyStrandReservationWork2 {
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
                    return FailingCallbacks.failWith(new IllegalStateException("팩터리 실패"));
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
}
