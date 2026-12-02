package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class NettyStrandIncomingEndTest extends NettyStrandIncomingEndWork2 {
    @Test
    void endedDoesNotExposeItsMutableCompletion()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();

        assertThat(request.ended()).isNotInstanceOf(ResultCompletion.class);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aPeerCancelEndsTheReceivedRequestAsPeerResetAndReturnsItsReservations(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        fixture = Objects.equals(transport, "tls") ? AppFixture.tls() : AppFixture.plain();
        final CompletableFuture<IncomingRequest> received = new CompletableFuture<>();
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .handler(received::complete)
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppFixture.loopback(listener)));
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
        final IncomingRequest request = takeReceived();

        sendReset(1, 0x1234);
        final RequestEnd end = fixture.result(request.ended());

        softly.assertThat(end.isPeerReset()).isTrue();
        softly.assertThat(end.isResponseAccepted()).isFalse();
        softly.assertThat(end.isConnectionEnd()).isFalse();
        softly.assertThat(end.errorCode()).isEqualTo(OptionalLong.of(0x1234));
        NettyRig.awaitTrue(() -> request.connection()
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
        final IncomingRequest request = takeReceived();
        sendReset(1, 4);
        fixture.result(request.ended());

        softly.assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
        softly.assertAll();
    }

    @Test
    void anAcceptedResponseEndsTheRequestAsResponseAcceptedAndALaterResetChangesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServerWithRawClient(received::add);
        peer.run(endpoint -> endpoint.request(AppFixture.TYPE, new byte[] {1}));
        final IncomingRequest request = takeReceived();

        softly.assertThat(kindOf(request.respond(Status.OK, new byte[] {2}))).isEqualTo(AcceptanceKind.ACCEPTED);
        final RequestEnd end = fixture.result(request.ended());
        sendReset(1, 4);
        softly.assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.ALREADY_RESPONDED);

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
        final IncomingRequest request = takeReceived();

        peer.disconnect();
        fixture.result(request.connection().closed());

        softly.assertThat(request.ended().isDone()).isTrue();
        softly.assertThat(request.ended().resultNow().isConnectionEnd()).isTrue();
        softly.assertThat(request.ended().resultNow().errorCode()).isEmpty();
        softly.assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.REQUEST_ENDED);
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
            if (started.incrementAndGet() != FIRST_COUNT) {
                throw new AssertionError("handler started more than once");
            }
            firstStarted.countDown();
            if (!release.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("handler was not released in time");
            }
        });
        final long[] second = new long[1];
        peer.run(endpoint -> {
            endpoint.request(AppFixture.TYPE, new byte[] {1});
            second[0] = endpoint.request(AppFixture.TYPE, new byte[] {2});
        });
        softly.assertThat(firstStarted.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        final IncomingRequest first = takeReceived();
        NettyRig.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 2);

        peer.run(endpoint -> endpoint.cancelRequest(second[0]));
        NettyRig.awaitTrue(() ->
                first.connection().resourceUsage(Resource.INCOMING_REQUESTS).current() == 1);
        release.countDown();

        NettyRig.awaitTrue(
                () -> first.connection().resourceUsage(Resource.HANDLER_TASKS).current() == 0);
        softly.assertThat(started.get()).isEqualTo(1);
        softly.assertThat(first.connection()
                        .resourceUsage(Resource.INCOMING_REQUESTS)
                        .current())
                .isEqualTo(1);
        softly.assertAll();
    }
}
