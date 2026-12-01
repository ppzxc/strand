package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestOutcomeTest extends RequestOutcomeFixture {
    @Test
    void aDeadlineOfZeroEndsAtOnceAsDeadlineExceededNotProcessedAndWritesNothing()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final int before = passage.writtenByteCount();

        final RequestHandle handle = send(Duration.ZERO);
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(passage.writtenBytes()).hasSize(before);
        softly.assertThat(rig.controls().peerWire().requestStreams()).isEmpty();
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertThat(rig.controls().connectionControl().used(Resource.OUTGOING_REQUESTS))
                .isZero();
        softly.assertAll();
    }

    @Test
    void aRequestWithoutADeadlineNeverExpiresNoMatterHowFarTheClockGoes()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();

        rig.controls().clockControl().advance(Duration.ofHours(10));
        rig.controls().driver().settle();

        softly.assertThat(handle.result().isDone()).isFalse();
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void theDeadlineCountsWhileTheCallWaitsForTheTransportThreadBeforeCoreRegistration()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        gate.close();
        final int before = passage.writtenByteCount();

        final RequestHandle handle = send(DEADLINE);
        rig.controls().clockControl().advance(DEADLINE.plusMillis(1));
        gate.open();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(passage.writtenBytes()).hasSize(before);
        softly.assertThat(rig.controls().peerWire().requestStreams()).isEmpty();
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aRequestWhoseDeadlineHoldsWhenItIsRegisteredIsSentNormally()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        gate.close();

        final RequestHandle handle = send(DEADLINE);
        rig.controls().clockControl().advance(DEADLINE.minusMillis(5));
        gate.open();
        rig.controls().driver().settle();

        softly.assertThat(handle.result().isDone()).isFalse();
        softly.assertThat(rig.controls().peerWire().requestStreams()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void aResponseReadInTheSameStepBeatsACancelQueuedForThatStep()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);
        gate.close();
        peer.respond(stream, Status.OK, new byte[] {7});
        rig.controls().peerWire().pump();

        handle.cancel();
        gate.open();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(result.payload()).containsExactly(7);
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aResponseReadInTheSameStepBeatsAnExpiryOfTheSameStep()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send(DEADLINE);
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);
        gate.close();
        peer.respond(stream, Status.OK, BODY);
        rig.controls().peerWire().pump();

        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        gate.open();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aCancelQueuedWithAnExpiryOfTheSameStepIsDecidedByTheClockFirstAndKeepsASingleResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send(DEADLINE);
        rig.controls().driver().settle();
        gate.close();

        handle.cancel();
        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        gate.open();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void aLateResponseAfterACancelDoesNotChangeTheResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);

        handle.cancel();
        rig.controls().driver().settle();
        rig.controls().driver().peerRespond(stream, Status.OK, BODY);

        assertOutcome(handle, Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void aLateResponseAfterAnExpiryDoesNotChangeTheResult()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send(DEADLINE);
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);

        softly.assertThat(peer.respond(stream, Status.OK, BODY)).isTrue();
        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        rig.controls().driver().settle();
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(firstResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.UNKNOWN);
        rig.controls().driver().sendPeerOutputs();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(firstResult.status());
        softly.assertThat(retainedResult.certainty()).isEqualTo(firstResult.certainty());
        softly.assertAll();
    }
}
