package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class RealTransportOutcomeTest extends RealTransportOutcomeFixture {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelWhileTheFrameIsPartiallyWrittenFinishesTheFrameThenResetsAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(null);

        big.cancel();
        expectOutcome(softly, big, Status.CANCELLED, Certainty.UNKNOWN);
        rig.relay().resume();

        expectServerGotTheWholeFrameThenTheCancelReset(softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelOfARequestBehindAPartiallyWrittenFrameIsCancelledNotProcessedAndNeverReachesTheServer(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(null);
        final RequestHandle queued = send(SMALL);

        queued.cancel();
        expectOutcome(softly, queued, Status.CANCELLED, Certainty.NOT_PROCESSED);
        rig.relay().resume();

        final IncomingRequest first = takeReceived();
        softly.assertThat(first.payload()).hasSize(BIG.length);
        softly.assertThat(big.result().isDone()).isFalse();
        softly.assertThat(rig.server().received().poll(500, TimeUnit.MILLISECONDS))
                .isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryWhileTheFrameIsPartiallyWrittenIsDeadlineExceededUnknownAndTheServerStillGetsTheWholeFrameThenReset(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(LONG_DEADLINE);

        expectOutcome(softly, big, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN);
        rig.relay().resume();

        expectServerGotTheWholeFrameThenTheCancelReset(softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryOfARequestWhoseWriteNeverStartedIsDeadlineExceededNotProcessedWithoutReset(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        blockWithAPartiallyWrittenRequest(null);
        final RequestHandle queued = send(SMALL, SHORT_DEADLINE);

        expectOutcome(softly, queued, Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED);
        rig.relay().resume();

        final IncomingRequest first = takeReceived();
        softly.assertThat(first.payload()).hasSize(BIG.length);
        softly.assertThat(rig.server().received().poll(500, TimeUnit.MILLISECONDS))
                .isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelAfterTheWholeFrameWasWrittenIsCancelledUnknownAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle small = send(SMALL);
        final IncomingRequest request = takeReceived();

        small.cancel();

        expectOutcome(softly, small, Status.CANCELLED, Certainty.UNKNOWN);
        awaitEnded(request);
        softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDisconnectEndsEveryRequestByHowFarItsFrameWasWrittenAndPreservesResultsBeforeTheClosedResult(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle written = send(SMALL);
        takeReceived();
        final RequestHandle partial = blockWithAPartiallyWrittenRequest(null);
        final RequestHandle unstarted = send(SMALL);

        rig.relay().killConnections();
        final CloseNotice notice =
                rig.fixture().result(rig.client().connection().closed());

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(written.result().isDone()).isTrue();
        softly.assertThat(partial.result().isDone()).isTrue();
        softly.assertThat(unstarted.result().isDone()).isTrue();
        expectOutcome(softly, written, Status.UNAVAILABLE, Certainty.UNKNOWN);
        expectOutcome(softly, partial, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        expectOutcome(softly, unstarted, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLateResetOrCloseAfterTheDisconnectChangesNoPreservedResult(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = new RealRig(tls);
        final RequestHandle partial = blockWithAPartiallyWrittenRequest(null);
        rig.relay().killConnections();
        rig.fixture().result(rig.client().connection().closed());

        partial.cancel();
        rig.client().connection().abort();

        expectOutcome(softly, partial, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertAll();
    }
}
