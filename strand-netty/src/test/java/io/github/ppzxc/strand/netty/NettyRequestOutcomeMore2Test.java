package io.github.ppzxc.strand.netty;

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
class NettyRequestOutcomeMore2Test extends NettyRequestOutcomeWork3 {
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
