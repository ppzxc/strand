package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
class NettyRealTransportOutcomeTest {
    private static final byte[] BIG = new byte[900 * 1024];
    private static final byte[] SMALL = {1, 2, 3};
    private static final Duration SHORT_DEADLINE = Duration.ofMillis(300);
    private static final Duration LONG_DEADLINE = Duration.ofSeconds(3);

    private static final long CANCEL_CODE = 4;

    private @Nullable NettyRealRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    private RequestHandle send(final byte[] body) {
        return rig.request(Request.of(AppFixture.TYPE, body));
    }

    private RequestHandle send(final byte[] body, final Duration deadline) {
        return rig.request(Request.of(AppFixture.TYPE, body), RequestOptions.deadlineAfter(deadline));
    }

    private static RequestResult await(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> handle.result().isDone());
        return handle.result().resultNow();
    }

    private RequestHandle blockWithAPartiallyWrittenRequest(final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        rig.pauseWrites();
        final long consumedBefore = rig.consumedBytes();
        final long stallsBefore = rig.stalledWrites();
        final RequestHandle big = deadline == null ? send(BIG) : send(BIG, deadline);
        rig.awaitStalls(stallsBefore + 1);
        assertThat(rig.consumedBytes() - consumedBefore).as("부분 진행").isPositive();
        return big;
    }

    private IncomingRequest takeReceived() throws InterruptedException, ExecutionException, TimeoutException {
        final IncomingRequest request = rig.pollReceived(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("서버가 요청을 받았다").isNotNull();
        return request;
    }

    private void receiveCancelledFrameAndProbeConnection(final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> rig.serverHighWater(Resource.INCOMING_BYTES) >= BIG.length);
        final IncomingRequest request = rig.pollReceived(1, TimeUnit.SECONDS);
        if (request != null) {
            softly.assertThat(request.payload()).hasSize(BIG.length);
            awaitEnded(request);
            softly.assertThat(request.ended().resultNow().isPeerReset()).isTrue();
            softly.assertThat(request.ended().resultNow().errorCode()).isEqualTo(OptionalLong.of(CANCEL_CODE));
        }
        NettyRealRig.awaitTrue(() -> rig.serverCurrentUsage(Resource.INCOMING_REQUESTS) == 0);
        awaitProbeConnection(softly);
    }

    private void awaitProbeConnection(final SoftAssertions softly)
            throws InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle probe = send(SMALL);
        IncomingRequest request = takeReceived();
        while (request.payload().length != SMALL.length) {
            request = takeReceived();
        }
        request.respond(Status.OK, new byte[0]);
        softly.assertThat(await(probe))
                .extracting(RequestResult::status, RequestResult::certainty)
                .containsExactly(Status.OK, Certainty.RESPONSE);
    }

    private static void awaitEnded(final IncomingRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRealRig.awaitTrue(() -> request.ended().isDone());
    }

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
