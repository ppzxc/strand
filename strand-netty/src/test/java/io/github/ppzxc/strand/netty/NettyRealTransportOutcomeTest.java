package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NettyRealTransportOutcomeTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelWhileTheFrameIsPartiallyWrittenFinishesTheFrameThenResetsAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle big = NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(rig, null);

        big.cancel();
        softly.assertThat(NettyRealTransportOutcomeSupport.await(big))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
        rig.relay().resume();

        NettyRealTransportOutcomeSupport.receiveCancelledFrameAndProbeConnection(rig, softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelOfARequestBehindAPartiallyWrittenFrameIsCancelledNotProcessedAndNeverReachesTheServer(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle big = NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(rig, null);
        final RequestHandle queued = NettyRealTransportOutcomeSupport.send(rig, NettyRealTransportOutcomeSupport.SMALL);

        queued.cancel();
        softly.assertThat(NettyRealTransportOutcomeSupport.await(queued))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.NOT_PROCESSED);
        rig.relay().resume();

        final IncomingRequest first = NettyRealTransportOutcomeSupport.takeReceived(rig);
        softly.assertThat(first.payload()).hasSize(NettyRealTransportOutcomeSupport.BIG.length);
        softly.assertThat(big.result().isDone()).isFalse();
        softly.assertThat(rig.server().pollReceived(500, TimeUnit.MILLISECONDS)).isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryWhileTheFrameIsPartiallyWrittenIsDeadlineExceededUnknownAndTheServerStillGetsTheWholeFrameThenReset(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle big = NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(
                rig, NettyRealTransportOutcomeSupport.LONG_DEADLINE);

        softly.assertThat(NettyRealTransportOutcomeSupport.await(big))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN);
        rig.relay().resume();

        NettyRealTransportOutcomeSupport.receiveCancelledFrameAndProbeConnection(rig, softly);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryOfARequestWhoseWriteNeverStartedIsDeadlineExceededNotProcessedWithoutReset(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(rig, null);
        final RequestHandle queued = NettyRealTransportOutcomeSupport.send(
                rig, NettyRealTransportOutcomeSupport.SMALL, NettyRealTransportOutcomeSupport.SHORT_DEADLINE);

        softly.assertThat(NettyRealTransportOutcomeSupport.await(queued))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED);
        rig.relay().resume();

        final IncomingRequest first = NettyRealTransportOutcomeSupport.takeReceived(rig);
        softly.assertThat(first.payload()).hasSize(NettyRealTransportOutcomeSupport.BIG.length);
        softly.assertThat(rig.server().pollReceived(500, TimeUnit.MILLISECONDS)).isNull();
        softly.assertThat(first.ended().isDone()).isFalse();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelAfterTheWholeFrameWasWrittenIsCancelledUnknownAndTheServerSeesTheCancelCode(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle small = NettyRealTransportOutcomeSupport.send(rig, NettyRealTransportOutcomeSupport.SMALL);
        final IncomingRequest request = NettyRealTransportOutcomeSupport.takeReceived(rig);

        small.cancel();

        softly.assertThat(NettyRealTransportOutcomeSupport.await(small))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.CANCELLED, Certainty.UNKNOWN);
        NettyRealTransportOutcomeSupport.awaitEnded(request);
        softly.assertThat(request.ended().resultNow().errorCode())
                .isEqualTo(OptionalLong.of(NettyRealTransportOutcomeSupport.CANCEL_CODE));
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDisconnectEndsEveryRequestByHowFarItsFrameWasWrittenAndPreservesResultsBeforeTheClosedResult(
            final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle written =
                NettyRealTransportOutcomeSupport.send(rig, NettyRealTransportOutcomeSupport.SMALL);
        NettyRealTransportOutcomeSupport.takeReceived(rig);
        final RequestHandle partial = NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(rig, null);
        final RequestHandle unstarted =
                NettyRealTransportOutcomeSupport.send(rig, NettyRealTransportOutcomeSupport.SMALL);

        rig.relay().killConnections();
        final CloseNotice notice = rig.local().closeNotice();

        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(written.result().isDone()).isTrue();
        softly.assertThat(partial.result().isDone()).isTrue();
        softly.assertThat(unstarted.result().isDone()).isTrue();
        softly.assertThat(NettyRealTransportOutcomeSupport.await(written))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.UNKNOWN);
        softly.assertThat(NettyRealTransportOutcomeSupport.await(partial))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertThat(NettyRealTransportOutcomeSupport.await(unstarted))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLateResetOrCloseAfterTheDisconnectChangesNoPreservedResult(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyRealRig rig = closeables.track(new NettyRealRig(tls));
        final RequestHandle partial = NettyRealTransportOutcomeSupport.blockWithAPartiallyWrittenRequest(rig, null);
        rig.relay().killConnections();
        rig.local().closeNotice();

        partial.cancel();
        rig.local().abortConnection();

        assertThat(NettyRealTransportOutcomeSupport.await(partial))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }
}
