package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestOutcomeConnectionTest extends RequestOutcomeFixture {
    @Test
    void aDisconnectBeforeTheLastByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(50, null);

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }

    @Test
    void aDisconnectAfterTheLastByteOfTheFrameWasWrittenIsUnavailableUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void aWriteFailureAfterTheWholeFrameWasWrittenIsUnavailableUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();

        passage.failWrites();
        final RequestHandle next = send();
        rig.controls().driver().settle();

        final RequestResult completedRequest = handle.result().resultNow();
        final RequestResult failedRequest = next.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(completedRequest.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(completedRequest.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(next.result().isDone()).isTrue();
        softly.assertThat(failedRequest.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(failedRequest.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void aWriteFailureAfterAResponseWasPreservedDoesNotChangeThatResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        rig.controls()
                .driver()
                .peerRespond(rig.controls().peerWire().requestStreams().get(0), Status.OK, new byte[] {1});

        passage.failWrites();
        send();
        rig.controls().driver().settle();

        assertOutcome(handle, Status.OK, Certainty.RESPONSE);
    }

    @Test
    void aDisconnectAfterAnExpiryDoesNotChangeThatResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send(DEADLINE);
        rig.controls().driver().settle();
        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        rig.controls().driver().settle();

        endConnection();

        assertOutcome(handle, Status.DEADLINE_EXCEEDED, Certainty.UNKNOWN);
    }

    @Test
    void aRequestOnAnEndedConnectionIsUnavailableNotProcessedAndCancelDoesNotMakeItCancelled()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        endConnection();
        final NioStrandConnection connection = peer.connection();
        peer.result(connection.closed());

        final RequestHandle handle = send();
        final RequestResult initialResult = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(initialResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(initialResult.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        handle.cancel();
        rig.controls().driver().settle();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void cancelOfAnAnsweredRequestKeepsTheResponseAsTheRetainedResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        rig.controls()
                .driver()
                .peerRespond(rig.controls().peerWire().requestStreams().get(0), Status.OK, new byte[] {9});

        handle.cancel();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelDoesNotReportWhetherTheCancelWorkedTheRetainedResultTellsIt()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);
        gate.close();
        peer.respond(stream, Status.NOT_FOUND, BODY);
        rig.controls().peerWire().pump();

        handle.cancel();
        gate.open();
        rig.controls().driver().settle();

        assertOutcome(handle, Status.NOT_FOUND, Certainty.RESPONSE);
    }

    @Test
    void everyPendingResultIsPreservedBeforeTheClosedResultCompletes()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle written = send();
        rig.controls().driver().settle();
        final RequestHandle unwritten = sendWithWriteLimit(0, null);

        endConnection();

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
