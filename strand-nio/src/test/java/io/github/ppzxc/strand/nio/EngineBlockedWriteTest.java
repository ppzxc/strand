package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EngineBlockedWriteTest extends EngineBlockedWriteFixture {
    @Test
    void aPeerThatDoesNotReadEndsTheConnectionWhenTheAckWaitRunsOut()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));

        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(10);
        final RequestHandle handle = send(connection);
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        expectUnresponsiveCloseRightAfterTheAckWait();

        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(result.resultNow().status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void theIdlePingIsDueOnScheduleWhileTheWriteIsBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        passage.writeCapacity(0);

        expectUnresponsiveCloseRightAfterTheAckWait();
        softly.assertThat(rig.controls().connectionControl().isClosed()).isTrue();
        softly.assertAll();
    }

    @Test
    void aRequestDeadlineStillPassesWhileTheWriteIsBlockedAfterAPartialWrite()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(10);
        final RequestHandle handle = connection.request(
                Request.of(EngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        tick(100);
        softly.assertThat(result.isDone()).isFalse();

        tick(5);
        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(result.resultNow().status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.UNKNOWN);
        softly.assertAll();
    }

    @Test
    void aRequestDeadlineThatPassesBeforeAnyByteWasWrittenIsNotProcessed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(0);
        final RequestHandle handle = connection.request(
                Request.of(EngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        tick(105);

        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(result.resultNow().status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void timeThatFlowedWhileBlockedIsNotAdvancedAgainWhenTheBlockClears()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(0);
        final RequestHandle handle = send(connection);
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();
        tick(ACK_TIMEOUT_MS - 400);

        passage.addWriteCapacity(PLENTY);
        rig.controls().driver().settle();

        tick(ACK_TIMEOUT_MS - 400);

        softly.assertThat(connection.closed().isDone()).isFalse();
        softly.assertThat(rig.controls().peerWire().requestStreams()).hasSize(1);
        rig.controls()
                .driver()
                .peerRespond(rig.controls().peerWire().requestStreams().get(0), 0, new byte[] {1});
        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertAll();
    }

    @Test
    void thePeersMessagesAreStillReadWhileTheWriteIsBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<IncomingRequest> received = new CopyOnWriteArrayList<>();
        useRig(EngineRigFactory.server(received::add, tuning()));
        passage.writeCapacity(0);

        peer.request(EngineRig.TYPE, new byte[] {1});
        rig.controls().driver().settle();

        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (received.isEmpty() && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(received).hasSize(1);
    }

    @Test
    void commandsFromOtherThreadsAreHandledWhileTheWriteIsBlocked()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(0);

        final RequestHandle pending = send(connection);
        final Result<RequestResult> result = pending.result();
        rig.controls().driver().settle();
        connection.close();
        rig.controls().driver().settle();
        softly.assertThat(result.isDone()).isFalse();

        connection.abort();
        rig.controls().driver().settle();
        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(peer.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertAll();
    }

    @Test
    void aWriteFailureWhileBlockedEndsTheConnectionAndTheWaitingRequest()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        useRig(EngineRigFactory.client(tuning()));
        final NioStrandConnection connection = peer.connection();
        passage.writeCapacity(10);
        final RequestHandle handle = send(connection);
        final Result<RequestResult> result = handle.result();
        rig.controls().driver().settle();

        rig.controls().passageControl().state().shutdownOutput();
        passage.addWriteCapacity(PLENTY);
        rig.controls().driver().settle();
        tick(FINISH_MS);

        softly.assertThat(result.isDone()).isTrue();
        softly.assertThat(result.resultNow().status()).isEqualTo(Status.UNAVAILABLE);

        softly.assertThat(result.resultNow().certainty()).isEqualTo(Certainty.NOT_PROCESSED);
        softly.assertThat(peer.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void aChunkStalledByABriefWriteBlockIsFinishedWithoutWaitingForAnotherEvent(final int blockedWrites)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final int pings = 500;
        final ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        for (int i = 0; i < pings; i++) {
            chunk.write(EngineReadPauseFixture.ping(i));
        }
        try (EngineConnectionEndFixture.FaultyPassage faulty = new EngineConnectionEndFixture.FaultyPassage()) {
            useRig(EngineRigFactory.client(tuning().passage(faulty::around)));
            final int before = passage.writtenByteCount();

            faulty.setBlockedWrites(blockedWrites);
            passage.inject(chunk.toByteArray());
            rig.controls().driver().settle();

            assertThat(passage.writtenByteCount() - before).isEqualTo(chunk.size());
        }
    }
}
