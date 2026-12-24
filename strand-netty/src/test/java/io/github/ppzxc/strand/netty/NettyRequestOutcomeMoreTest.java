package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyRequestOutcomeMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void cancelAfterPartialProgressFinishesTheFrameThenResetsAndIsCancelledUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 50, null);

        handle.cancel();
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.CANCELLED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        NettyRequestOutcomeSupport.releaseWrites(rig);
        NettyRigSupport.awaitTrue(() -> rig.peer().resets().size() == 1);

        softly.assertThat(rig.peer().requestStreams()).hasSize(1);
        softly.assertThat(rig.peer().resets().get(0)[0])
                .isEqualTo(rig.peer().requestStreams().get(0));
        softly.assertThat(rig.peer()
                        .eventKinds()
                        .subList(
                                rig.peer().eventKinds().size() - 2,
                                rig.peer().eventKinds().size()))
                .containsExactly(Event.Kind.REQUEST_RECEIVED, Event.Kind.REQUEST_RESET);
        softly.assertAll();
    }

    @Test
    void cancelAfterTheWholeFrameWasWrittenSendsResetAndIsCancelledUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);

        handle.cancel();

        NettyRequestOutcomeSupport.assertOutcome(handle, Status.CANCELLED, Certainty.UNKNOWN);
        NettyRigSupport.awaitTrue(() -> rig.peer().resets().size() == 1);
    }

    @Test
    void expiryBeforeAnyByteOfTheFrameWasWrittenIsDeadlineExceededNotProcessedWithoutReset()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle =
                NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 0, NettyRequestOutcomeSupport.DEADLINE);

        rig.loop().advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        NettyRequestOutcomeSupport.releaseWrites(rig);
        rig.peer().settle();

        softly.assertThat(rig.peer().requestStreams()).isEmpty();
        softly.assertThat(rig.peer().resets()).isEmpty();
        softly.assertAll();
    }

    @Test
    void expiryAfterPartialProgressFinishesTheFrameThenResetsAndIsDeadlineExceededUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle =
                NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 50, NettyRequestOutcomeSupport.DEADLINE);

        rig.loop().advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        NettyRequestOutcomeSupport.releaseWrites(rig);
        NettyRigSupport.awaitTrue(() -> rig.peer().resets().size() == 1);

        softly.assertThat(rig.peer().requestStreams()).hasSize(1);
        softly.assertAll();
    }

    @Test
    void expiryAfterTheWholeFrameWasWrittenSendsResetAndIsDeadlineExceededUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig, NettyRequestOutcomeSupport.DEADLINE);
        final long stream = NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);

        rig.loop().advance(NettyRequestOutcomeSupport.DEADLINE.plusMillis(5));

        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        softly.assertThat(result.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
        NettyRigSupport.awaitTrue(() -> rig.peer().resets().size() == 1);
        softly.assertThat(rig.peer().resets().get(0)).containsExactly(stream, ErrorCode.CANCEL);
        softly.assertAll();
    }

    @Test
    void aDisconnectBeforeAnyByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 0, null);

        NettyRequestOutcomeSupport.endConnection(rig);

        NettyRequestOutcomeSupport.assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }

    @Test
    void aDisconnectBeforeTheLastByteOfTheFrameWasWrittenIsUnavailableNotProcessed()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.sendWithWriteLimit(rig, 50, null);

        NettyRequestOutcomeSupport.endConnection(rig);

        NettyRequestOutcomeSupport.assertOutcome(handle, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
    }

    @Test
    void aDisconnectAfterTheLastByteOfTheFrameWasWrittenIsUnavailableUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);

        NettyRequestOutcomeSupport.endConnection(rig);

        NettyRequestOutcomeSupport.assertOutcome(handle, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void aWriteFailureAfterTheWholeFrameWasWrittenIsUnavailableUnknown()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        NettyRequestOutcomeSupport.awaitPeerStream(rig, 1);

        rig.channel().failWrites();
        final RequestHandle next = NettyRequestOutcomeSupport.send(rig);

        NettyRigSupport.awaitTrue(
                () -> handle.result().isDone() && next.result().isDone());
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
        final NettyRig rig = closeables.track(NettyRig.client());
        final RequestHandle handle = NettyRequestOutcomeSupport.send(rig);
        rig.peer().respond(NettyRequestOutcomeSupport.awaitPeerStream(rig, 1), Status.OK, new byte[] {1});
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult firstResult = handle.result().resultNow();
        softly.assertThat(firstResult.status()).isEqualTo(Status.OK);
        softly.assertThat(firstResult.certainty()).isEqualTo(Certainty.RESPONSE);

        rig.channel().failWrites();
        NettyRequestOutcomeSupport.send(rig);
        rig.local().closeNotice();

        final RequestResult retainedResult = handle.result().resultNow();
        softly.assertThat(retainedResult.status()).isEqualTo(Status.OK);
        softly.assertThat(retainedResult.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertAll();
    }
}
