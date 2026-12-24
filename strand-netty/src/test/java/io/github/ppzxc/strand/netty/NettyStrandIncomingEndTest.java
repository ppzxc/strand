package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@SuppressWarnings("NullAway.Init")
class NettyStrandIncomingEndTest {
    AppFixture fixture;

    PeerLink peer;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @AfterEach
    @SuppressWarnings("RedundantNullCheck")
    void cleanUp() {
        if (peer != null) {
            peer.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }

    void startServerWithRawClient(final RequestHandler handler)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        fixture = AppFixture.plain();
        peer = NettyStrandIncomingEndSupport.rawClient(fixture, handler);
        peer.run(endpoint -> {});
        NettyRigSupport.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
    }

    @Test
    void endedDoesNotExposeItsMutableCompletion()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = NettyStrandIncomingEndSupport.takeReceived(received);

        assertThat(request.ended()).isNotInstanceOf(ResultCompletion.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandIncomingEndSupport#transports")
    void aPeerCancelEndsTheReceivedRequestAsPeerResetAndReturnsItsReservations(
            final String transport, final Supplier<AppFixture> createFixture)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        fixture = createFixture.get();
        final CompletableFuture<IncomingRequest> received = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(received::complete)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppSupport.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener)));
        final RequestHandle handle = connection.request(Request.of(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = AppFixture.get(received);

        handle.cancel();
        final RequestEnd end = fixture.result(request.ended());

        softly.assertThat(end.isPeerReset()).isTrue();
        softly.assertThat(end.errorCode()).isEqualTo(OptionalLong.of(4));
        softly.assertThat(request.connection()
                        .resourceUsage(Resource.INCOMING_REQUESTS)
                        .current())
                .isZero();
        connection.abort();
        listener.close();
        softly.assertAll();
    }

    @Test
    void aPeerResetEndsTheReceivedRequestAsPeerResetWithItsErrorCode()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = NettyStrandIncomingEndSupport.takeReceived(received);

        NettyStrandIncomingEndSupport.sendReset(peer, 1, 0x1234);
        final RequestEnd end = fixture.result(request.ended());

        softly.assertThat(end.isPeerReset()).isTrue();
        softly.assertThat(end.isResponseAccepted()).isFalse();
        softly.assertThat(end.isConnectionEnd()).isFalse();
        softly.assertThat(end.errorCode()).isEqualTo(OptionalLong.of(0x1234));
        NettyRigSupport.awaitTrue(() -> request.connection()
                                .resourceUsage(Resource.INCOMING_REQUESTS)
                                .current()
                        == 0
                && request.connection().resourceUsage(Resource.INCOMING_BYTES).current() == 0);
        softly.assertThat(request.connection()
                        .resourceUsage(Resource.INCOMING_BYTES)
                        .current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void respondingToARequestThePeerResetReportsRequestEndedAndLeavesTheEndAsPeerReset()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = NettyStrandIncomingEndSupport.takeReceived(received);
        NettyStrandIncomingEndSupport.sendReset(peer, 1, 4);
        fixture.result(request.ended());

        softly.assertThat(NettyStrandIncomingEndSupport.kindOf(request.respond(Status.OK, new byte[0])))
                .isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
        softly.assertAll();
    }

    @Test
    void anAcceptedResponseEndsTheRequestAsResponseAcceptedAndALaterResetChangesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = NettyStrandIncomingEndSupport.takeReceived(received);

        softly.assertThat(NettyStrandIncomingEndSupport.kindOf(request.respond(Status.OK, new byte[] {2})))
                .isEqualTo(AcceptanceKind.ACCEPTED);
        final RequestEnd end = fixture.result(request.ended());
        NettyStrandIncomingEndSupport.sendReset(peer, 1, 4);
        softly.assertThat(NettyStrandIncomingEndSupport.kindOf(request.respond(Status.OK, new byte[0])))
                .isEqualTo(AcceptanceKind.ALREADY_RESPONDED);

        softly.assertThat(end.isResponseAccepted()).isTrue();
        softly.assertThat(end.errorCode()).isEmpty();
        softly.assertThat(request.ended().resultNow().isResponseAccepted()).isTrue();
        softly.assertAll();
    }

    @Test
    void aConnectionEndEndsTheRequestAsConnectionEndAndIsPreservedBeforeTheClosedResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = NettyStrandIncomingEndSupport.takeReceived(received);

        peer.disconnect();
        fixture.result(request.connection().closed());

        softly.assertThat(request.ended().isDone()).isTrue();
        softly.assertThat(request.ended().resultNow().isConnectionEnd()).isTrue();
        softly.assertThat(request.ended().resultNow().errorCode()).isEmpty();
        softly.assertThat(NettyStrandIncomingEndSupport.kindOf(request.respond(Status.OK, new byte[0])))
                .isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertAll();
    }

    @Test
    void aRequestThatEndedWhileWaitingForTheHandlerExecutorNeverStartsItsHandler()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger started = new AtomicInteger();
        startServerWithRawClient(request -> {
            received.add(request);
            NettyStrandIncomingEndSupport.requireFirstHandler(started);
            firstStarted.countDown();
            assertTrue(release.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS), "handler was not released in time");
        });
        final long[] second = new long[1];
        peer.run(endpoint -> {
            endpoint.request(AppFixture.TYPE, new byte[] {1});
            second[0] = endpoint.request(AppFixture.TYPE, new byte[] {2});
        });
        softly.assertThat(firstStarted.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        final IncomingRequest first = NettyStrandIncomingEndSupport.takeReceived(received);
        NettyRigSupport.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 2);

        peer.run(endpoint -> endpoint.cancelRequest(second[0]));
        NettyRigSupport.awaitTrue(() ->
                first.connection().resourceUsage(Resource.INCOMING_REQUESTS).current() == 1);
        release.countDown();

        NettyRigSupport.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        softly.assertThat(started.get()).isEqualTo(1);
        softly.assertThat(first.connection()
                        .resourceUsage(Resource.INCOMING_REQUESTS)
                        .current())
                .isEqualTo(1);
        softly.assertAll();
    }
}
