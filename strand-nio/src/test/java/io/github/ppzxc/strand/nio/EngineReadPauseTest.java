package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EngineReadPauseTest extends EngineReadPauseFixture {
    @Test
    void aPeerThatSendsOnlyPingsWithoutReadingIsReadOnlyUpToTheQueueLimitAndThenTheConnectionEnds()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(2, 2));
        rig.controls().passageControl().writes().writeCapacity(0);

        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);
        rig.controls().driver().settle();

        final long limitFrames = (2L * 2 * MAX_FRAME_SIZE + MAX_FRAME_SIZE) / PING_FRAME;
        softly.assertThat(flood.delivered()).isBetween((int) limitFrames - 10, (int) limitFrames + 64 + 10);
        softly.assertThat(flood.remaining()).isPositive();

        expectUnresponsiveClose();
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheRefusalPath()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = EngineRigFactory.client(tuning(0, 2));
        rig.controls().passageControl().writes().writeCapacity(0);

        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::requestToClient);
        rig.controls().driver().settle();

        softly.assertThat(flood.delivered()).isBetween(1000, 2300);
        softly.assertThat(flood.remaining()).isPositive();

        expectUnresponsiveClose();
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheResponsePath()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        rig = EngineRigFactory.server(
                request -> {
                    request.respond(0, new byte[100]);
                },
                tuning(2, 2));
        rig.controls().passageControl().writes().writeCapacity(0);

        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::requestToServer);
        rig.controls().driver().settle();

        softly.assertThat(flood.delivered()).isBetween(300, 5000);
        softly.assertThat(flood.remaining()).isPositive();

        expectUnresponsiveClose();
        softly.assertAll();
    }

    @Test
    void readingStartsAgainWhenTheQueueDropsBelowTheLimit()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(2, 2));
        rig.controls().passageControl().writes().writeCapacity(0);
        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);
        rig.controls().driver().settle();
        softly.assertThat(flood.remaining()).isPositive();

        rig.controls().passageControl().writes().addWriteCapacity(PLENTY);
        rig.controls().driver().settle();

        softly.assertThat(flood.remaining()).isZero();
        softly.assertThat(flood.delivered()).isEqualTo(FLOOD_SIZE);
        softly.assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        softly.assertAll();
    }

    @Test
    void twoCompliantPeersThatFillTheFlowControlLimitDoNotTripTheReadPauseOrDeadlock()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final long concurrent = 2;
        final List<IncomingRequest> received = new CopyOnWriteArrayList<>();
        final byte[] body = new byte[MAX_FRAME_SIZE - HEADER];
        rig = EngineRigFactory.server(
                request -> {
                    received.add(request);
                    request.respond(0, body);
                },
                tuning(concurrent, concurrent));

        rig.controls().passageControl().writes().writeCapacity(0);
        final List<RequestHandle> mine = new ArrayList<>();
        for (int i = 0; i < concurrent; i++) {
            mine.add(rig.controls().connectionControl().request(Request.of(EngineRig.TYPE, body)));
            rig.controls().peerControl().request(EngineRig.TYPE, body);
        }
        rig.controls().driver().settle();
        waitFor(() -> received.size() == concurrent);
        rig.controls().driver().settle();

        flood.flood(1, EngineReadPauseFixture::ping);
        rig.controls().driver().settle();
        softly.assertThat(flood.remaining()).isZero();
        softly.assertThat(flood.delivered()).isEqualTo(1);

        rig.controls().passageControl().writes().addWriteCapacity(PLENTY);
        rig.controls().driver().settle();
        final byte[] responseBody = {1};
        for (final long stream : rig.controls().peerWire().requestStreams()) {
            rig.controls().driver().peerRespond(stream, 0, responseBody);
        }
        softly.assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        for (final RequestHandle handle : mine) {
            final boolean complete = handle.result().isDone();
            softly.assertThat(complete).isTrue();
        }
        softly.assertThat(rig.controls().peerWire().requestStreams()).hasSize((int) concurrent);
        softly.assertAll();
    }

    @Test
    void theAbsoluteLimitFromTheSettingReachesTheEngine()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.client(tuning(2, 2).writeQueueBytes(MAX_FRAME_SIZE));
        rig.controls().passageControl().writes().writeCapacity(0);

        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);
        rig.controls().driver().settle();

        final int capFrames = MAX_FRAME_SIZE / PING_FRAME;
        assertThat(flood.delivered()).isBetween(capFrames - 10, capFrames + 64 + 10);
    }

    @Test
    void theTransportThreadDoesNotWakeUpEmptyWhileReadingIsPaused()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(2, 2));
        rig.controls().passageControl().writes().writeCapacity(0);
        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);
        rig.controls().driver().settle();
        softly.assertThat(flood.remaining()).isPositive();

        final long calls = rig.controls().passageControl().state().awaitCalls();

        rig.controls().driver().settle();
        softly.assertThat(rig.controls().passageControl().state().awaitCalls()).isEqualTo(calls);
        softly.assertAll();
    }

    @Test
    void theTransportThreadDoesNotSpinWhileInputIsStalledOnBlockedOutput()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(2, 2).perConnection(STALLING_PER_CONN));
        rig.controls().passageControl().writes().writeCapacity(0);
        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);

        TimeUnit.MILLISECONDS.sleep(STALL_SETTLE_MS);
        softly.assertThat(flood.remaining()).isPositive();

        final long calls = rig.controls().passageControl().state().awaitCalls();
        TimeUnit.MILLISECONDS.sleep(STALL_OBSERVE_MS);

        softly.assertThat(rig.controls().passageControl().state().awaitCalls() - calls)
                .isLessThanOrEqualTo(STALL_AWAITS);
        softly.assertAll();
    }

    @Test
    void inputStalledOnBlockedOutputResumesWhenWritesAreAllowed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning(2, 2).perConnection(STALLING_PER_CONN));
        rig.controls().passageControl().writes().writeCapacity(0);
        flood.flood(FLOOD_SIZE, EngineReadPauseFixture::ping);
        TimeUnit.MILLISECONDS.sleep(STALL_SETTLE_MS);
        final int deliveredBefore = flood.delivered();

        rig.controls().passageControl().writes().writeCapacity(PLENTY);
        waitFor(() -> flood.delivered() > deliveredBefore);
        softly.assertThat(flood.delivered()).isGreaterThan(deliveredBefore);
        softly.assertThat(rig.controls().connectionControl().isClosed()).isFalse();
        softly.assertAll();
    }

    @Test
    void aResponseBehindAPeerRequestInOneChunkIsReadWhileTheWriteIsBlockedAndTheOutgoingLimitIsReached()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final List<IncomingRequest> received = new CopyOnWriteArrayList<>();
        rig = EngineRigFactory.server(received::add);
        final RequestHandle answered =
                rig.controls().connectionControl().request(Request.of(EngineRig.TYPE, new byte[1]));
        rig.controls().driver().settle();
        final long stream = rig.controls().peerWire().requestStreams().get(0);
        rig.controls().passageControl().writes().writeCapacity(0);
        for (int i = 1; i < RIG_STREAMS; i++) {
            rig.controls().connectionControl().request(Request.of(EngineRig.TYPE, new byte[1]));
        }
        rig.controls().driver().settle();

        final ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        chunk.write(requestToServer(0));
        chunk.write(frame(EngineRig.TYPE, 0, 0, stream, new byte[] {7}));
        rig.controls().passageControl().writes().inject(chunk.toByteArray());
        rig.controls().driver().settle();

        softly.assertThat(answered.result().isDone()).isTrue();
        waitFor(() -> received.size() == 1);
        softly.assertAll();
    }
}
