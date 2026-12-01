package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event.Kind;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequestOutcomeWriteTest extends RequestOutcomeFixture {
    @Test
    void cancelBeforeAnyByteOfTheFrameWasWrittenIsCancelledNotProcessedWithoutReset()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(0, null);

        handle.cancel();
        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().passageControl().state().wakeup();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(rig.controls().peerWire().requestStreams()).isEmpty();
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void cancelAfterPartialProgressFinishesTheFrameThenResetsAndIsCancelledUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(50, null);

        handle.cancel();
        rig.controls().driver().settle();
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().passageControl().state().wakeup();
        rig.controls().driver().settle();

        softly.assertThat(rig.controls().peerWire().requestStreams()).hasSize(1);
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertThat(rig.controls().peerWire().resets().get(0)[0])
                .isEqualTo(rig.controls().peerWire().requestStreams().get(0));
        softly.assertThat(rig.controls()
                        .peerWire()
                        .eventKinds()
                        .subList(
                                rig.controls().peerWire().eventKinds().size() - 2,
                                rig.controls().peerWire().eventKinds().size()))
                .containsExactly(Kind.REQUEST_RECEIVED, Kind.REQUEST_RESET);
        softly.assertAll();
    }

    @Test
    void cancelAfterTheWholeFrameWasWrittenSendsResetAndIsCancelledUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send();
        rig.controls().driver().settle();

        handle.cancel();
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void expiryBeforeAnyByteOfTheFrameWasWrittenIsDeadlineExceededNotProcessedWithoutReset()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(0, DEADLINE);

        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(rig.controls().peerWire().requestStreams()).isEmpty();
        softly.assertThat(rig.controls().peerWire().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiryAfterPartialProgressFinishesTheFrameThenResetsAndIsDeadlineExceededUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(50, DEADLINE);

        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        rig.controls().driver().settle();
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        passage.writeCapacity(Long.MAX_VALUE);
        rig.controls().passageControl().state().wakeup();
        rig.controls().driver().settle();

        softly.assertThat(rig.controls().peerWire().requestStreams()).hasSize(1);
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void expiryAfterTheWholeFrameWasWrittenSendsResetAndIsDeadlineExceededUnknown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client());
        final RequestHandle handle = send(DEADLINE);
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);

        rig.controls().clockControl().advance(DEADLINE.plusMillis(5));
        rig.controls().driver().settle();

        final RequestResult result = handle.result().resultNow();
        softly.assertThat(handle.result().isDone()).isTrue();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertThat(rig.controls().peerWire().resets()).hasSize(1);
        softly.assertThat(rig.controls().peerWire().resets().get(0)).containsExactly(stream, ErrorCode.CANCEL);
        softly.assertAll();
    }

    @Test
    void aDisconnectBeforeAnyByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle handle = sendWithWriteLimit(0, null);

        endConnection();

        assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }
}
