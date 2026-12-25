package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EngineOutputFailureTest extends RequestOutcomeFixture {
    private static final Duration FINISH = Duration.ofMillis(100);

    private RequestHandle failTheNextWrite() {
        passage.failWrites();
        final RequestHandle failing = send();
        rig.controls().driver().settle();
        return failing;
    }

    private long streamOf(final int index) {
        return rig.controls().peerWire().requestStreams().get(index);
    }

    private void expectDisconnectedByTheWriteFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = rig.controls().connectionControl().closeNotice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(IOException.class).hasToString("java.io.IOException: 쓰기 실패");
    }

    @Test
    void responsesThatArriveAfterAWriteFailedAreDeliveredUntilThePeerEnds()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle first = send();
        final RequestHandle second = send();
        rig.controls().driver().settle();
        final RequestHandle unwritten = failTheNextWrite();

        rig.controls().driver().peerRespond(streamOf(0), Status.OK, BODY);
        rig.controls().driver().peerRespond(streamOf(1), Status.NOT_FOUND, BODY);
        assertOutcome(first, Status.OK, Certainty.RESPONSE);
        assertOutcome(second, Status.NOT_FOUND, Certainty.RESPONSE);
        assertThat(rig.controls().connectionControl().isClosed()).isFalse();

        endConnectionFromThePeer();

        assertOutcome(unwritten, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        expectDisconnectedByTheWriteFailure();
    }

    private RequestHandle handOneRequestThenFillTheBlockedOutput(final EngineRigTuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final int frameSize = EngineReadPauseFixture.MAX_FRAME_SIZE;
        useRig(EngineRigFactory.client(tuning.peerConfig(config -> config.maxFrameSize(frameSize))));
        final RequestHandle handed = send();
        rig.controls().driver().settle();
        passage.writeCapacity(0);
        final Request filling = Request.of(EngineRig.TYPE, new byte[frameSize - EngineReadPauseFixture.HEADER]);
        for (int i = 1; i < EngineReadPauseFixture.RIG_STREAMS; i++) {
            rig.controls().connectionControl().request(filling);
        }
        rig.controls().driver().settle();
        return handed;
    }

    private void injectPeerRequestsFollowedByTheResponse() throws IOException {
        final ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        for (int i = 0; i < EngineReadPauseFixture.RIG_STREAMS; i++) {
            chunk.write(EngineReadPauseFixture.requestToClient(i));
        }
        chunk.write(EngineReadPauseFixture.frame(EngineRig.TYPE, 0, 0, streamOf(0), BODY));
        passage.inject(chunk.toByteArray());
        rig.controls().driver().settle();
    }

    @ParameterizedTest
    @ValueSource(longs = {EngineReadPauseFixture.MAX_FRAME_SIZE, EngineReadPauseFixture.PLENTY})
    void outputThatCanNoLongerLeaveDoesNotStopReadingThePeersResponse(final long writeQueueBytes)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle answered =
                handOneRequestThenFillTheBlockedOutput(new EngineRigTuning().writeQueueBytes(writeQueueBytes));
        injectPeerRequestsFollowedByTheResponse();
        assertThat(answered.result().isDone()).isFalse();

        passage.failWrites();
        passage.addWriteCapacity(1);
        rig.controls().driver().settle();

        assertOutcome(answered, Status.OK, Certainty.RESPONSE);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void aWriteThatFailsAtAnyPointOfAChunkDoesNotStrandTheRestOfIt(final int blockedWrites)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (EngineConnectionEndFixture.FaultyPassage faulty = new EngineConnectionEndFixture.FaultyPassage()) {
            final RequestHandle answered = handOneRequestThenFillTheBlockedOutput(
                    new EngineRigTuning().passage(faulty::around).writeQueueBytes(EngineReadPauseFixture.PLENTY));

            faulty.failWriteAfter(blockedWrites);
            injectPeerRequestsFollowedByTheResponse();

            assertOutcome(answered, Status.OK, Certainty.RESPONSE);
        }
    }

    @Test
    void aPeerThatNeverEndsAfterAWriteFailedIsDroppedAtTheCloseFinishDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client(new EngineRigTuning().closeFinish(FINISH)));
        final RequestHandle written = send();
        rig.controls().driver().settle();
        final RequestHandle unwritten = failTheNextWrite();
        assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs()).isBetween(1L, FINISH.toMillis() + 1);

        rig.controls().clockControl().advance(FINISH.minusMillis(1));
        rig.controls().driver().settle();
        assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        rig.controls().clockControl().advance(Duration.ofMillis(1));
        rig.controls().driver().settle();

        assertThat(rig.controls().connectionControl().isClosed()).isTrue();
        assertOutcome(written, Status.UNAVAILABLE, Certainty.UNKNOWN);
        assertOutcome(unwritten, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        expectDisconnectedByTheWriteFailure();
    }

    @Test
    void aPeersCloseThatArrivesAfterAWriteFailedEndsTheConnectionAtOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        useRig(EngineRigFactory.client());
        final RequestHandle written = send();
        rig.controls().driver().settle();
        failTheNextWrite();

        rig.controls().peerWire().respond(streamOf(0), Status.OK, BODY);
        rig.controls().peerWire().close(0);
        rig.controls().driver().sendPeerOutputs();

        assertOutcome(written, Status.OK, Certainty.RESPONSE);
        final CloseNotice notice = rig.controls().connectionControl().closeNotice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
    }
}
