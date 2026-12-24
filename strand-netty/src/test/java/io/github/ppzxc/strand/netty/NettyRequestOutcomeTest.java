package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyRequestOutcomeTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aDeadlineOfZeroEndsAtOnceAsDeadlineExceededNotProcessedAndWritesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final long before = rig.written();

        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, Duration.ZERO);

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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);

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
        final NettyRig rig = closeables.track(NettyRig.client());
        rig.closeGate();
        final long before = rig.written();

        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        rig.advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(1));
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
        final NettyRig rig = closeables.track(NettyRig.client());
        rig.closeGate();

        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        rig.advance(NettyRequestOutcomeSupport.DEADLINE.minusMillis(5));
        rig.openGate();

        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        assertThat(handle.result().isDone()).isFalse();
    }

    @Test
    void aResponseReadInTheSameStepBeatsACancelQueuedForThatStep()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        final byte[] response = rig.detachedResponse(stream, Status.OK, NettyRequestOutcomeSupport.BODY);

        rig.inSameStep(() -> rig.advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5)), response);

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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        rig.closeGate();

        handle.cancel();
        rig.advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));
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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        final byte[] late = rig.detachedResponse(stream, Status.OK, NettyRequestOutcomeSupport.BODY);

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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);
        final byte[] late = rig.detachedResponse(stream, Status.OK, NettyRequestOutcomeSupport.BODY);

        rig.advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));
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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 0, null);

        handle.cancel();
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        NettyRequestOutcomeSupport.releaseWrites(rig);
        rig.settle();

        softly.assertThat(rig.peerRequestStreams()).isEmpty();
        softly.assertThat(rig.peerResets()).isEmpty();
        softly.assertAll();
    }
}
