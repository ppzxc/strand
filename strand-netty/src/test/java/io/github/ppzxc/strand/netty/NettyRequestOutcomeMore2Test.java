package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyRequestOutcomeMore2Test {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aDisconnectAfterAnExpiryDoesNotChangeThatResult()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        rig.loop().advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.UNKNOWN);

        NettyRequestOutcomeSupport.endConnection(rig);

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestOnAnEndedConnectionIsUnavailableNotProcessedAndCancelDoesNotMakeItCancelled()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        NettyRequestOutcomeSupport.endConnection(rig);

        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        rig.peer().respond(NettyRequestOutcomeSupport.awaitPeerStream(rig, 1), Status.OK, new byte[] {9});
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.OK);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.RESPONSE);

        handle.cancel();
        rig.peer().settle();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.OK);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(rig.peer().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelDoesNotReportWhetherTheCancelWorkedTheRetainedResultTellsIt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        final byte[] response = rig.peer().detachedResponse(stream, Status.NOT_FOUND, NettyRequestOutcomeSupport.BODY);

        rig.loop().inSameStep(handle::cancel, response);

        NettyRequestOutcomeSupport.assertOutcome(handle, Status.NOT_FOUND, Certainty.RESPONSE);
    }

    @Test
    void everyPendingResultIsPreservedBeforeTheClosedResultCompletes()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle written = NettyRequestOutcomeSupport.send(rig);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        final RequestHandle unwritten = NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 0, null);

        NettyRequestOutcomeSupport.endConnection(rig);

        NettyRigSupport.awaitTrue(
                () -> written.result().isDone() && unwritten.result().isDone());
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
