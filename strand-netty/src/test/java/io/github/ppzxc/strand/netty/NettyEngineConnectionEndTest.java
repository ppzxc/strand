package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineConnectionEndTest {
    private static final byte[] BODY = new byte[20];
    private static final long FINISH_MS = 100;

    private @Nullable NettyEngineRig rig;

    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    private NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().closeFinish(Duration.ofMillis(FINISH_MS)));
        return rig;
    }

    private RequestHandle send() {
        return rig.request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    private CloseNotice notice() throws InterruptedException, ExecutionException, TimeoutException {
        return rig.closeNotice();
    }

    private RequestHandle sendAndAwaitPeer() throws InterruptedException {
        final RequestHandle handle = send();
        rig.awaitPeerRequests(1);
        return handle;
    }

    private RequestResult result(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        return rig.result(handle.result());
    }

    @Test
    void closingTheConnectionLetsPendingStreamsFinishThenBothSidesAreToldItWasAClose()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.closeConnection();
        rig.settleLoop();
        softly.assertThat(pending.result().isDone()).isFalse();

        rig.peerRespond(rig.peerRequestStreams().get(0), 0, new byte[] {7});
        softly.assertThat(result(pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(0, Certainty.RESPONSE);

        rig.awaitPeerEnded();
        rig.peerHangsUp();
        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        softly.assertThat(rig.peerEventKinds()).contains(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void aRequestIssuedWhileClosingEndsWithTheUnavailableResultNotAnException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.closeConnection();
        rig.settleLoop();

        final RequestHandle late = send();

        softly.assertThat(result(late))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(pending.result().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void cancellingWhileClosingEndsWithTheCancelledResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.closeConnection();
        rig.settleLoop();

        pending.cancel();

        final RequestResult outcome = result(pending);
        assertThat(outcome)
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void whenThePeerDropsTheConnectionTheNoticeCarriesTheEndOfStreamException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        softly.assertThat(result(pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void whenThePeerHangsUpWhileClosingTheNoticeIsOneDisconnectWithTheEndOfStreamException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.closeConnection();
        rig.settleLoop();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        softly.assertThat(result(pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aReadFailureIsCarriedInTheNotice()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final IOException failure = new IOException("읽기 실패");

        rig.fireReadFailure(failure);

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).containsSame(failure);
        softly.assertAll();
    }

    @Test
    void aWriteFailureIsCarriedInTheNotice()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        rig.failWrites();

        send();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void afterTheCloseExchangeTheEngineClosesOnlyItsOutputAndEndsOnceThePeerHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();

        rig.closeConnection();

        rig.awaitPeerEnded();
        softly.assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aReadFailureAfterClosedIsNotANewNotice()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        rig.closeConnection();
        rig.awaitPeerEnded();

        rig.fireReadFailure(new IOException("읽기 실패"));

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aWriteFailureRightAfterClosedIsNeitherInTheNoticeNorANewOne()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        rig.failWrites();

        rig.peerClose(0);
        rig.tick(FINISH_MS + 5);

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void closeAndEndOfStreamReadTogetherAreOneCloseNoticeWithoutAnIoException()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        rig.peerClose(0);
        rig.peerHangsUp();

        final CloseNotice notice = notice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void anInputTheEndpointRejectsEndsTheConnectionAndPendingRequestsGetTheCoreResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.inject(new byte[] {0, 0, 0, 1, 0, 0, 0, 0});
        rig.tick(FINISH_MS + 5);

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        softly.assertThat(result(pending))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOverThePeersConcurrentStreamLimitEndsAtOnceWithUnavailableAndNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().peerConfig(config -> config.maxConcurrentStreams(1)));
        final RequestHandle first = sendAndAwaitPeer();

        final RequestHandle second = send();

        softly.assertThat(result(second))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(first.result().isDone()).isFalse();
        softly.assertThat(rig.closed()).isFalse();
        softly.assertAll();
    }
}
