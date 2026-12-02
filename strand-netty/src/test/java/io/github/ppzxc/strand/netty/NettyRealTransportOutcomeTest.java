package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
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
class NettyRealTransportOutcomeTest extends NettyRealTransportOutcomeWork4 {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelWhileTheFrameIsPartiallyWrittenFinishesTheFrameThenResetsAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(null);

        big.cancel();
        softly.assertThat(await(big))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
        rig.resumeWrites();

        receiveCancelledFrameAndProbeConnection(softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelOfARequestBehindAPartiallyWrittenFrameIsCancelledNotProcessedAndNeverReachesTheServer(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(null);
        final RequestHandle queued = send(SMALL);

        queued.cancel();
        softly.assertThat(await(queued))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.NOT_PROCESSED);
        rig.resumeWrites();

        final IncomingRequest first = takeReceived();
        softly.assertThat(first.payload()).hasSize(BIG.length);
        softly.assertThat(big.result().isDone()).isFalse();
        softly.assertThat(rig.pollReceived(500, TimeUnit.MILLISECONDS)).isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryWhileTheFrameIsPartiallyWrittenIsDeadlineExceededUnknownAndTheServerStillGetsTheWholeFrameThenReset(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        final RequestHandle big = blockWithAPartiallyWrittenRequest(LONG_DEADLINE);

        softly.assertThat(await(big))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN);
        rig.resumeWrites();

        receiveCancelledFrameAndProbeConnection(softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryOfARequestWhoseWriteNeverStartedIsDeadlineExceededNotProcessedWithoutReset(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        blockWithAPartiallyWrittenRequest(null);
        final RequestHandle queued = send(SMALL, SHORT_DEADLINE);

        softly.assertThat(await(queued))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED);
        rig.resumeWrites();

        final IncomingRequest first = takeReceived();
        softly.assertThat(first.payload()).hasSize(BIG.length);
        softly.assertThat(rig.pollReceived(500, TimeUnit.MILLISECONDS)).isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelAfterTheWholeFrameWasWrittenIsCancelledUnknownAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        final RequestHandle small = send(SMALL);
        final IncomingRequest request = takeReceived();

        small.cancel();

        softly.assertThat(await(small))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
        awaitEnded(request);
        softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDisconnectEndsEveryRequestByHowFarItsFrameWasWrittenAndPreservesResultsBeforeTheClosedResult(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = new NettyRealRig(tls);
        final RequestHandle written = send(SMALL);
        takeReceived();
        final RequestHandle partial = blockWithAPartiallyWrittenRequest(null);
        final RequestHandle unstarted = send(SMALL);

        rig.disconnect();
        final CloseNotice notice = rig.closeNotice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(written.result().isDone()).isTrue();
        softly.assertThat(partial.result().isDone()).isTrue();
        softly.assertThat(unstarted.result().isDone()).isTrue();
        softly.assertThat(await(written))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertThat(await(partial))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(await(unstarted))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLateResetOrCloseAfterTheDisconnectChangesNoPreservedResult(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = new NettyRealRig(tls);
        final RequestHandle partial = blockWithAPartiallyWrittenRequest(null);
        rig.disconnect();
        rig.closeNotice();

        partial.cancel();
        rig.abortConnection();

        assertThat(await(partial))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }
}
