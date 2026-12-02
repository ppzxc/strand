package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineReadPauseTest extends NettyEngineReadPauseWork3 {
    @Test
    void aPeerThatSendsOnlyPingsWithoutReadingIsReadOnlyUpToTheQueueLimitAndThenTheConnectionEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(2, 2));
        rig.writeCapacity(0);

        final CompletableFuture<@Nullable Void> flood = rig.flood(FLOOD_SIZE, NettyEngineReadPauseTest::ping);
        awaitReadPaused();

        final long limitFrames = (2L * 2 * MAX_FRAME_SIZE + MAX_FRAME_SIZE) / PING_FRAME;
        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.flooded()).isBetween((int) limitFrames - 100, (int) limitFrames + SOCKET_SLACK);

        softly.assertThat(unresponsiveNotice())
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheRefusalPath()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(0, 2));
        rig.writeCapacity(0);

        final CompletableFuture<@Nullable Void> flood =
                rig.flood(FLOOD_SIZE, NettyEngineReadPauseTest::requestToClient);
        awaitReadPaused();

        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.flooded()).isBetween(1000, 2300 + SOCKET_SLACK);

        softly.assertThat(unresponsiveNotice())
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheResponsePath()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.server(request -> request.respond(0, new byte[100]), tuning(2, 2));
        rig.writeCapacity(0);

        final CompletableFuture<@Nullable Void> flood =
                rig.flood(FLOOD_SIZE, NettyEngineReadPauseTest::requestToServer);
        awaitReadPaused();

        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.flooded()).isBetween(300, 5000 + SOCKET_SLACK);

        softly.assertThat(unresponsiveNotice())
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void readingStartsAgainWhenTheQueueDropsBelowTheLimit()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(2, 2));
        rig.writeCapacity(0);
        final CompletableFuture<@Nullable Void> flood = rig.flood(FLOOD_SIZE, NettyEngineReadPauseTest::ping);
        awaitReadPaused();
        softly.assertThat(flood.isDone()).isFalse();

        rig.addWriteCapacity(PLENTY);

        flood.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        NettyRig.awaitTrue(() -> rig.writtenBytes() >= (long) FLOOD_SIZE * PING_FRAME);
        NettyRig.awaitTrue(rig::autoReadEnabled);
        softly.assertThat(rig.closed()).isFalse();
        softly.assertAll();
    }

    @Test
    void twoCompliantPeersThatFillTheFlowControlLimitDoNotTripTheReadPauseOrDeadlock()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final int concurrent = 2;
        final List<IncomingRequest> received = new CopyOnWriteArrayList<>();
        final byte[] body = new byte[MAX_FRAME_SIZE - HEADER];
        rig = NettyEngineRig.server(
                request -> {
                    received.add(request);
                    request.respond(0, body);
                },
                tuning(concurrent, concurrent));
        rig.writeCapacity(0);
        final List<RequestHandle> mine = new ArrayList<>();
        for (int i = 0; i < concurrent; i++) {
            mine.add(rig.request(Request.of(NettyEngineRig.TYPE, body)));
            rig.requestPeer(body);
        }
        NettyRig.awaitTrue(() -> received.size() == concurrent);
        rig.settleLoop();

        softly.assertThat(rig.autoReadEnabled()).isTrue();

        rig.addWriteCapacity(PLENTY);
        for (final long stream : rig.awaitPeerRequests(concurrent)) {
            ackPeer(rig, stream);
        }
        for (final RequestHandle handle : mine) {
            softly.assertThat(rig.result(handle.result()).certainty()).isNotNull();
        }
        softly.assertThat(rig.closed()).isFalse();
        softly.assertThat(rig.peerRequestStreams()).hasSize(concurrent);
        softly.assertAll();
    }

    @Test
    void theAbsoluteLimitFromTheSettingReachesTheEngine()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(2, 2).writeQueueBytes(MAX_FRAME_SIZE));
        rig.writeCapacity(0);

        final CompletableFuture<@Nullable Void> flood = rig.flood(FLOOD_SIZE, NettyEngineReadPauseTest::ping);
        awaitReadPaused();

        final int capFrames = MAX_FRAME_SIZE / PING_FRAME;
        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.flooded()).isBetween(capFrames - 100, capFrames + SOCKET_SLACK);
        softly.assertThat(rig.flooded()).isLessThan(2925 - 100);
        softly.assertAll();
    }
}
