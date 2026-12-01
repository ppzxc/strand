package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.EOFException;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EngineConnectionEndTest extends EngineConnectionEndFixture {
    @Test
    void closingTheConnectionLeavesPendingStreamsUnfinished()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();

        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        assertThat(pending.result().isDone()).isFalse();
    }

    @Test
    void pendingStreamCanFinishAndBothSidesAreToldTheConnectionClosed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        rig.controls()
                .driver()
                .peerRespond(rig.controls().peerWire().requestStreams().get(0), 0, new byte[] {7});
        expectOutcome(pending, 0, Certainty.RESPONSE);

        rig.controls().peerWire().hangup();
        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        expectCloseSender(notice, CloseNotice.Sender.LOCAL);
    }

    @Test
    void aRequestIssuedWhileClosingEndsWithTheUnavailableResultNotAnException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        final RequestHandle late = send();
        rig.controls().driver().settle();

        expectOutcome(late, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(pending.result().isDone()).isFalse();
        softly.assertAll();
    }

    @Test
    void cancellingWhileClosingEndsWithTheCancelledResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        pending.cancel();
        rig.controls().driver().settle();

        softly.assertThat(pending.result().isDone()).isTrue();
        softly.assertThat(pending.result().resultNow().status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(pending.result().resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void whenThePeerDropsTheConnectionTheNoticeCarriesTheEndOfStreamException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();

        rig.controls().peerWire().hangup();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        expectOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void whenThePeerHangsUpWhileClosingTheNoticeIsOneDisconnectWithTheEndOfStreamException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        rig.controls().peerWire().hangup();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        expectOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void afterTheCloseExchangeTheEngineClosesOnlyItsOutputAndEndsOnceThePeerHangsUp()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());

        rig.controls().connectionControl().close();
        rig.controls().driver().settle();

        softly.assertThat(rig.controls().peerWire().sawEnd()).isTrue();
        softly.assertThat(rig.controls().connectionControl().isClosed()).isFalse();

        rig.controls().peerWire().hangup();

        final CloseNotice notice = notice();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void closeAndEndOfStreamReadTogetherAreOneCloseNoticeWithoutAnIoException()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = EngineRigFactory.client(tuning());
        rig.controls().peerWire().close(0);
        rig.controls().peerWire().pump();
        rig.controls().peerWire().hangup();

        final CloseNotice notice = notice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertThat(notice.cause()).isEmpty();
        softly.assertAll();
    }

    @Test
    void anInputTheEndpointRejectsEndsTheConnectionAndPendingRequestsGetTheCoreResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        final RequestHandle pending = send();
        rig.controls().driver().settle();

        rig.controls().passageControl().writes().inject(new byte[] {0, 0, 0, 1, 0, 0, 0, 0});

        final CloseNotice notice = noticeAfterAdvancing();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        expectOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOverThePeersConcurrentStreamLimitEndsAtOnceWithUnavailableAndNotProcessed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning().peerConfig(config -> config.maxConcurrentStreams(1)));
        final RequestHandle first = send();
        rig.controls().driver().settle();

        final RequestHandle second = send();
        rig.controls().driver().settle();

        expectOutcome(second, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(first.result().isDone()).isFalse();
        softly.assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        softly.assertAll();
    }
}
