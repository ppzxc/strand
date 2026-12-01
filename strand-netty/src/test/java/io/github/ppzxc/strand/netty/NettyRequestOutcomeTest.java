package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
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
class NettyRequestOutcomeTest {
    private static final Duration DEADLINE = Duration.ofMillis(10);
    private static final byte[] BODY = new byte[200];

    private @Nullable NettyRig rig;

    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    private RequestHandle send(final Duration deadline) {
        return rig.request(Request.of(NettyRig.TYPE, BODY), RequestOptions.deadlineAfter(deadline));
    }

    private RequestHandle send() {
        return rig.request(Request.of(NettyRig.TYPE, BODY));
    }

    private static RequestResult assertOutcome(final RequestHandle handle, final int status, final Certainty certainty)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.certainty()).isEqualTo(certainty);
        return result;
    }

    private long awaitPeerStream(final int count) throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(() -> rig.peerRequestStreams().size() >= count);
        return rig.peerRequestStreams().get(count - 1);
    }

    private RequestHandle sendWithWriteLimit(final long bytes, final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long writtenBefore = rig.written();
        final long stallsBefore = rig.stalls();
        rig.writeCapacity(bytes);
        final RequestHandle handle = deadline == null ? send() : send(deadline);
        NettyRig.awaitTrue(() -> rig.stalls() > stallsBefore);
        assertThat(rig.written() - writtenBefore).isEqualTo(Math.min(bytes, frameBytes()));
        return handle;
    }

    private static long frameBytes() {
        return 20L + BODY.length;
    }

    private void releaseWrites() {
        rig.writeCapacity(Long.MAX_VALUE);
    }

    private void endConnection() throws InterruptedException, ExecutionException, TimeoutException {
        rig.peerHangsUp();
        rig.closeNotice();
    }

    @Test
    void aDeadlineOfZeroEndsAtOnceAsDeadlineExceededNotProcessedAndWritesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final long before = rig.written();

        final RequestHandle handle = send(Duration.ZERO);

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(rig.written()).isEqualTo(before);
        rig.settle();
        softly.assertThat(rig.peerRequestStreams()).isEmpty();
        softly.assertThat(rig.peerResets()).isEmpty();
        NettyRig.awaitTrue(() -> rig.used(Resource.OUTGOING_REQUESTS) == 0);
        softly.assertAll();
    }

    @Test
    void aRequestWithoutADeadlineNeverExpiresNoMatterHowFarTheClockGoes()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        awaitPeerStream(1);

        rig.advance(Duration.ofHours(10));
        rig.settle();

        softly.assertThat(handle.result().isDone()).isFalse();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void theDeadlineCountsWhileTheCallWaitsForTheTransportBeforeCoreRegistration()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        rig.closeGate();
        final long before = rig.written();

        final RequestHandle handle = send(DEADLINE);
        rig.advance(DEADLINE.plusMillis(1));
        rig.openGate();

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(rig.written()).isEqualTo(before);
        rig.settle();
        softly.assertThat(rig.peerRequestStreams()).isEmpty();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aRequestWhoseDeadlineHoldsWhenItIsRegisteredIsSentNormally()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        rig.closeGate();

        final RequestHandle handle = send(DEADLINE);
        rig.advance(DEADLINE.minusMillis(5));
        rig.openGate();

        awaitPeerStream(1);
        assertThat(handle.result().isDone()).isFalse();
    }

    @Test
    void aResponseReadInTheSameStepBeatsACancelQueuedForThatStep()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        final long stream = awaitPeerStream(1);
        final byte[] response = rig.detachedResponse(stream, Status.OK, new byte[] {7});

        rig.inSameStep(handle::cancel, response);

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(result.payload()).containsExactly(7);
        rig.settle();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aResponseReadInTheSameStepBeatsAnExpiryOfTheSameStep()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send(DEADLINE);
        final long stream = awaitPeerStream(1);
        final byte[] response = rig.detachedResponse(stream, Status.OK, BODY);

        rig.inSameStep(() -> rig.advance(DEADLINE.plusMillis(5)), response);

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        rig.settle();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aCancelQueuedWithAnExpiryOfTheSameStepIsDecidedByTheClockFirstAndKeepsASingleResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send(DEADLINE);
        awaitPeerStream(1);
        rig.closeGate();

        handle.cancel();
        rig.advance(DEADLINE.plusMillis(5));
        rig.openGate();

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        NettyRig.awaitTrue(() -> rig.peerResets().size() == 1);
        rig.settle();
        softly.assertThat(rig.peerResets()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void aLateResponseAfterACancelDoesNotChangeTheResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        final long stream = awaitPeerStream(1);
        final byte[] late = rig.detachedResponse(stream, Status.OK, BODY);

        handle.cancel();
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        rig.inSameStep(() -> {}, late);

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aLateResponseAfterAnExpiryDoesNotChangeTheResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send(DEADLINE);
        final long stream = awaitPeerStream(1);
        final byte[] late = rig.detachedResponse(stream, Status.OK, BODY);

        rig.advance(DEADLINE.plusMillis(5));
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        rig.inSameStep(() -> {}, late);

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void cancelBeforeAnyByteOfTheFrameWasWrittenIsCancelledNotProcessedWithoutReset()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(0, null);

        handle.cancel();
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        releaseWrites();
        rig.settle();

        softly.assertThat(rig.peerRequestStreams()).isEmpty();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelAfterPartialProgressFinishesTheFrameThenResetsAndIsCancelledUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(50, null);

        handle.cancel();
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        releaseWrites();
        NettyRig.awaitTrue(() -> rig.peerResets().size() == 1);

        softly.assertThat(rig.peerRequestStreams()).hasSize(1);
        softly.assertThat(rig.peerResets().get(0)[0])
                .isEqualTo(rig.peerRequestStreams().get(0));
        softly.assertThat(rig.peerEventKinds()
                        .subList(
                                rig.peerEventKinds().size() - 2,
                                rig.peerEventKinds().size()))
                .containsExactly(Event.Kind.REQUEST_RECEIVED, Event.Kind.REQUEST_RESET);
        softly.assertAll();
    }

    @Test
    void cancelAfterTheWholeFrameWasWrittenSendsResetAndIsCancelledUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        final RequestHandle handle = send();
        awaitPeerStream(1);

        handle.cancel();

        assertOutcome(handle, Status.CANCELLED, Certainty.UNKNOWN);
        NettyRig.awaitTrue(() -> rig.peerResets().size() == 1);
    }

    @Test
    void expiryBeforeAnyByteOfTheFrameWasWrittenIsDeadlineExceededNotProcessedWithoutReset()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(0, DEADLINE);

        rig.advance(DEADLINE.plusMillis(5));
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        releaseWrites();
        rig.settle();

        softly.assertThat(rig.peerRequestStreams()).isEmpty();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiryAfterPartialProgressFinishesTheFrameThenResetsAndIsDeadlineExceededUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(50, DEADLINE);

        rig.advance(DEADLINE.plusMillis(5));
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        releaseWrites();
        NettyRig.awaitTrue(() -> rig.peerResets().size() == 1);

        softly.assertThat(rig.peerRequestStreams()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void expiryAfterTheWholeFrameWasWrittenSendsResetAndIsDeadlineExceededUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send(DEADLINE);
        final long stream = awaitPeerStream(1);

        rig.advance(DEADLINE.plusMillis(5));

        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        NettyRig.awaitTrue(() -> rig.peerResets().size() == 1);
        softly.assertThat(rig.peerResets().get(0)).containsExactly(stream, ErrorCode.CANCEL);
        softly.assertAll();
    }

    @Test
    void aDisconnectBeforeAnyByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(0, null);

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }

    @Test
    void aDisconnectBeforeTheLastByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        final RequestHandle handle = sendWithWriteLimit(50, null);

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }

    @Test
    void aDisconnectAfterTheLastByteOfTheFrameWasWrittenIsUnavailableUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        final RequestHandle handle = send();
        awaitPeerStream(1);

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void aWriteFailureAfterTheWholeFrameWasWrittenIsUnavailableUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        awaitPeerStream(1);

        rig.failWrites();
        final RequestHandle next = send();

        NettyRig.awaitTrue(() -> handle.result().isDone() && next.result().isDone());
        final RequestResult completedRequest = handle.result().resultNow();
        final RequestResult failedRequest = next.result().resultNow();
        softly.assertThat(completedRequest.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(completedRequest.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(failedRequest.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(failedRequest.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void aWriteFailureAfterAResponseWasPreservedDoesNotChangeThatResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        rig.peerRespond(awaitPeerStream(1), Status.OK, new byte[] {1});
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.OK);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.RESPONSE);

        rig.failWrites();
        send();
        rig.closeNotice();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.OK);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertAll();
    }

    @Test
    void aDisconnectAfterAnExpiryDoesNotChangeThatResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send(DEADLINE);
        awaitPeerStream(1);
        rig.advance(DEADLINE.plusMillis(5));
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.UNKNOWN);

        endConnection();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOnAnEndedConnectionIsUnavailableNotProcessedAndCancelDoesNotMakeItCancelled()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        endConnection();

        final RequestHandle handle = send();
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        handle.cancel();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void cancelOfAnAnsweredRequestKeepsTheResponseAsTheRetainedResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle handle = send();
        rig.peerRespond(awaitPeerStream(1), Status.OK, new byte[] {9});
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.OK);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.RESPONSE);

        handle.cancel();
        rig.settle();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.OK);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelDoesNotReportWhetherTheCancelWorkedTheRetainedResultTellsIt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyRig.client();
        final RequestHandle handle = send();
        final long stream = awaitPeerStream(1);
        final byte[] response = rig.detachedResponse(stream, Status.NOT_FOUND, BODY);

        rig.inSameStep(handle::cancel, response);

        assertOutcome(handle, Status.NOT_FOUND, Certainty.RESPONSE);
    }

    @Test
    void everyPendingResultIsPreservedBeforeTheClosedResultCompletes()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        rig = NettyRig.client();
        final RequestHandle written = send();
        awaitPeerStream(1);
        final RequestHandle unwritten = sendWithWriteLimit(0, null);

        endConnection();

        NettyRig.awaitTrue(() -> written.result().isDone() && unwritten.result().isDone());
        final RequestResult writtenResult = written.result().resultNow();
        final RequestResult unwrittenResult = unwritten.result().resultNow();
        softly.assertThat(written.result().isDone()).isTrue();
        softly.assertThat(writtenResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(writtenResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(unwritten.result().isDone()).isTrue();
        softly.assertThat(unwrittenResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(unwrittenResult.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }
}
