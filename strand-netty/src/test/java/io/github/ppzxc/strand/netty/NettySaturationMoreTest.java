package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixtureWork.TYPE;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettySaturationMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aPerConnectionHandlerSlotShortageRefusesTheRequestAndReturnsTheCountAndBytesTakenFirst()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().connectionHandlerTasks(1).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final CompletableFuture<NettyStrandConnection> serverSide = new CompletableFuture<>();
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(request -> {
                    serverSide.complete(request.connection());
                    hold.await();
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        connection.request(Request.of(TYPE, AppSupport.bytes(NettySaturationSupport.FIRST_PAYLOAD)));
        final NettyStrandConnection accepted = serverSide.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final RequestResult refused = clientFixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("second"))).result());
        hold.countDown();

        softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).rejections())
                .isEqualTo(1);
        softly.assertThat(accepted.resourceUsage(Resource.HANDLER_TASKS).highWater())
                .isEqualTo(1);
        softly.assertThat(app.resourceUsage(Resource.HANDLER_TASKS).rejections())
                .isZero();
        softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).current())
                .isEqualTo(1);
        softly.assertThat(app.resourceUsage(Resource.INCOMING_BYTES).current())
                .isEqualTo(AppSupport.bytes(NettySaturationSupport.FIRST_PAYLOAD).length);
        softly.assertAll();
    }

    @Test
    void refusingManyRequestsForSelfSaturationNeverEndsTheConnectionAndLaterRequestsStillWork()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerIncoming(1, 1 << 20).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CountDownLatch hold = new CountDownLatch(1);
        final BlockingQueue<IncomingRequest> seen = new LinkedBlockingQueue<>();
        final NettyStrandServer app = AppSupport.acceptingServer(server)
                .handler(request -> {
                    seen.add(request);
                    NettySaturationSupport.respondOrHold(request, hold);
                })
                .build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle occupying = connection.request(Request.of(TYPE, AppSupport.bytes("x")));
        softly.assertThat(seen.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)).isNotNull();

        for (int i = 0; i < 5; i++) {
            final RequestResult refused = clientFixture.result(
                    connection.request(Request.of(TYPE, AppSupport.bytes("y"))).result());
            softly.assertThat(refused.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(refused.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(connection.closed().isDone()).isFalse();
        hold.countDown();
        final IncomingRequest held = seen.poll(1, TimeUnit.SECONDS);
        softly.assertThat(held).isNull();
        occupying.cancel();
        NettySaturationSupport.awaitTrue(
                () -> app.resourceUsage(Resource.INCOMING_REQUESTS).current() == 0);
        final RequestResult successfulResult = clientFixture.result(
                connection.request(Request.of(TYPE, AppSupport.bytes("z"))).result());

        softly.assertThat(successfulResult.status()).isEqualTo(Status.OK);
        softly.assertThat(app.resourceUsage(Resource.INCOMING_REQUESTS).rejections())
                .isEqualTo(5);
        softly.assertThat(connection.closed().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void aRetryAfterAResourceShortageIsJudgedAsEndedBeforeAnyShortage()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture server = closeables.track(
                new AppFixture.LimitSpec().ownerResponseBytes(4).plain());
        final AppFixture clientFixture = closeables.track(AppFixture.plain());
        final CompletableFuture<IncomingRequest> seen = new CompletableFuture<>();
        final NettyStrandServer app =
                AppSupport.acceptingServer(server).handler(seen::complete).build();
        final Listener listener = AppSupport.listen(closeables, app);
        final NettyStrandConnection connection =
                AppFixture.get(clientFixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(TYPE, AppSupport.bytes("q")));
        final IncomingRequest request = seen.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        final ResponseAcceptance shortage = server.result(request.respond(Status.OK, AppSupport.bytes("12345")));
        handle.cancel();
        NettySaturationSupport.awaitTrue(() -> request.ended().isDone());
        final ResponseAcceptance retried = server.result(request.respond(Status.OK, AppSupport.bytes("12345")));

        softly.assertThat(shortage.kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
        softly.assertThat(shortage.resource()).hasValue(Resource.RESPONSE_BYTES);
        softly.assertThat(retried.kind()).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).current()).isZero();
        softly.assertThat(app.resourceUsage(Resource.RESPONSE_BYTES).rejections())
                .isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void onlyOneResponseCommandWaitsPerRequestEvenWhenTheBodyIsEmptyAndReservesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();
        try (NettyServerRig rig = new NettyServerRig(received::add)) {
            rig.peerRequest(new byte[] {1});
            final IncomingRequest request = received.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            softly.assertThat(request).isNotNull();
            rig.closeGate();

            final Result<ResponseAcceptance> first = request.respond(Status.OK, new byte[0]);
            final Result<ResponseAcceptance> second = request.respond(Status.OK, new byte[0]);

            softly.assertThat(first.isDone()).isFalse();
            softly.assertThat(second.isDone()).isTrue();
            softly.assertThat(second.resultNow().kind()).isEqualTo(AcceptanceKind.RESOURCE_EXHAUSTED);
            softly.assertThat(second.resultNow().resource()).hasValue(Resource.RESPONSE_BYTES);
            rig.openGate();
            NettySaturationSupport.awaitTrue(first::isDone);
            softly.assertThat(first.resultNow().kind()).isEqualTo(AcceptanceKind.ACCEPTED);
            softly.assertThat(
                            request.respond(Status.OK, new byte[0]).resultNow().kind())
                    .isEqualTo(AcceptanceKind.ALREADY_RESPONDED);
        }
        softly.assertAll();
    }

    @Test
    void cancelAndCloseProgressWhileRequestCountAndObservationLimitsAreFullAndTheDefaultCloseNoticeStillFits()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(
                new AppFixture.LimitSpec().perConnection(2).observations(1, 64).plain());
        final NettyStrandServer server =
                AppSupport.acceptingServer(fixture).handler(r -> {}).build();
        final Listener listener = AppSupport.listen(closeables, server);
        final NettyStrandClient client = fixture.clientBuilder().build();
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        final RequestHandle first = connection.request(Request.of(TYPE, AppSupport.bytes("a")));
        final RequestHandle second = connection.request(Request.of(TYPE, AppSupport.bytes("b")));
        final CountDownLatch release = new CountDownLatch(1);
        final Observation occupying = first.result().observe(result -> AppSupport.await(release), fixture.pool);
        final RequestResult countFull = connection
                .request(Request.of(TYPE, AppSupport.bytes("c")))
                .result()
                .resultNow();
        final Observation general = second.result().observe(result -> {});
        final CompletableFuture<CloseNotice> notice = new CompletableFuture<>();
        final Observation closeNotice = connection.closed().observe(notice::complete);
        final Observation closeObserver = connection.closed().observe(n -> {});

        softly.assertThat(countFull.resource()).hasValue(Resource.OUTGOING_REQUESTS);
        softly.assertThat(general.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(closeNotice.isDone()).isFalse();
        softly.assertThat(closeObserver.failureNow()).get().isInstanceOf(ResourceExhaustedException.class);
        softly.assertThat(connection.resourceUsage(Resource.OBSERVATIONS).current())
                .isEqualTo(1);

        first.cancel();
        second.cancel();
        NettySaturationSupport.awaitTrue(
                () -> first.result().isDone() && second.result().isDone());
        connection.close();
        final CloseNotice closed = notice.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        softly.assertThat(first.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(second.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(closed.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).current())
                .isZero();
        softly.assertThat(connection.resourceUsage(Resource.OUTGOING_REQUESTS).rejections())
                .isEqualTo(1);
        softly.assertThat(occupying.isDone()).isFalse();
        release.countDown();
        NettySaturationSupport.awaitTrue(occupying::isDone);
        NettySaturationSupport.awaitTrue(
                () -> connection.resourceUsage(Resource.OBSERVATIONS).current() == 0);
        softly.assertAll();
    }
}
