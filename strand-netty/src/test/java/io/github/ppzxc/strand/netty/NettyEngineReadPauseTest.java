package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyEngineReadPauseTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void aPeerThatSendsOnlyPingsWithoutReadingIsReadOnlyUpToTheQueueLimitAndThenTheConnectionEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineReadPauseSupport.tuning(2, 2)));
        rig.testChannel().capacity(0);

        final CompletableFuture<@Nullable Void> flood =
                rig.sockets().flood(NettyEngineReadPauseSupport.FLOOD_SIZE, NettyEngineReadPauseSupport::ping);
        NettyEngineReadPauseSupport.awaitReadPaused(rig);

        final long limitFrames =
                (2L * 2 * NettyEngineReadPauseSupport.MAX_FRAME_SIZE + NettyEngineReadPauseSupport.MAX_FRAME_SIZE)
                        / NettyEngineReadPauseSupport.PING_FRAME;
        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.sockets().flooded())
                .isBetween((int) limitFrames - 100, (int) limitFrames + NettyEngineReadPauseSupport.SOCKET_SLACK);

        softly.assertThat(NettyEngineReadPauseSupport.unresponsiveNotice(rig))
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, NettyEngineReadPauseSupport.UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheRefusalPath()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineReadPauseSupport.tuning(0, 2)));
        rig.testChannel().capacity(0);

        final CompletableFuture<@Nullable Void> flood = rig.sockets()
                .flood(NettyEngineReadPauseSupport.FLOOD_SIZE, NettyEngineReadPauseSupport::requestToClient);
        NettyEngineReadPauseSupport.awaitReadPaused(rig);

        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.sockets().flooded()).isBetween(1000, 2300 + NettyEngineReadPauseSupport.SOCKET_SLACK);

        softly.assertThat(NettyEngineReadPauseSupport.unresponsiveNotice(rig))
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, NettyEngineReadPauseSupport.UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void aPeerThatSendsOnlyRequestsWithoutReadingEndsTheConnectionOnTheResponsePath()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.server(
                request -> request.respond(0, new byte[100]), NettyEngineReadPauseSupport.tuning(2, 2)));
        rig.testChannel().capacity(0);

        final CompletableFuture<@Nullable Void> flood = rig.sockets()
                .flood(NettyEngineReadPauseSupport.FLOOD_SIZE, NettyEngineReadPauseSupport::requestToServer);
        NettyEngineReadPauseSupport.awaitReadPaused(rig);

        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.sockets().flooded()).isBetween(300, 5000 + NettyEngineReadPauseSupport.SOCKET_SLACK);

        softly.assertThat(NettyEngineReadPauseSupport.unresponsiveNotice(rig))
                .extracting(CloseNotice::kind, CloseNotice::errorCode)
                .containsExactly(CloseNotice.Kind.ERROR_CLOSE, NettyEngineReadPauseSupport.UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void readingStartsAgainWhenTheQueueDropsBelowTheLimit()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineReadPauseSupport.tuning(2, 2)));
        rig.testChannel().capacity(0);
        final CompletableFuture<@Nullable Void> flood =
                rig.sockets().flood(NettyEngineReadPauseSupport.FLOOD_SIZE, NettyEngineReadPauseSupport::ping);
        NettyEngineReadPauseSupport.awaitReadPaused(rig);
        softly.assertThat(flood.isDone()).isFalse();

        rig.testChannel().addCapacity(NettyEngineReadPauseSupport.PLENTY);

        flood.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        NettyRigSupport.awaitTrue(() -> rig.testChannel().written()
                >= (long) NettyEngineReadPauseSupport.FLOOD_SIZE * NettyEngineReadPauseSupport.PING_FRAME);
        NettyRigSupport.awaitTrue(rig.loop()::autoReadEnabled);
        softly.assertThat(rig.local().closed()).isFalse();
        softly.assertAll();
    }

    @Test
    void twoCompliantPeersThatFillTheFlowControlLimitDoNotTripTheReadPauseOrDeadlock()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final int concurrent = 2;
        final List<IncomingRequest> received = new CopyOnWriteArrayList<>();
        final byte[] body = new byte[NettyEngineReadPauseSupport.MAX_FRAME_SIZE - NettyEngineReadPauseSupport.HEADER];
        final NettyEngineRig rig = closeables.track(NettyEngineRig.server(
                request -> {
                    received.add(request);
                    request.respond(0, body);
                },
                NettyEngineReadPauseSupport.tuning(concurrent, concurrent)));
        rig.testChannel().capacity(0);
        final List<RequestHandle> mine = new ArrayList<>();
        for (int i = 0; i < concurrent; i++) {
            mine.add(rig.local().request(Request.of(NettyEngineRig.TYPE, body)));
            rig.peer().request(body);
        }
        NettyRigSupport.awaitTrue(() -> received.size() == concurrent);
        rig.loop().settleLoop();

        softly.assertThat(rig.loop().autoReadEnabled()).isTrue();

        rig.testChannel().addCapacity(NettyEngineReadPauseSupport.PLENTY);
        for (final long stream : rig.peer().awaitRequests(concurrent)) {
            NettyEngineReadPauseSupport.ackPeer(rig, stream);
        }
        for (final RequestHandle handle : mine) {
            softly.assertThat(rig.local().result(handle.result()).certainty()).isNotNull();
        }
        softly.assertThat(rig.local().closed()).isFalse();
        softly.assertThat(rig.peer().requestStreams()).hasSize(concurrent);
        softly.assertAll();
    }

    @Test
    void theAbsoluteLimitFromTheSettingReachesTheEngine()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(
                NettyEngineReadPauseSupport.tuning(2, 2).writeQueueBytes(NettyEngineReadPauseSupport.MAX_FRAME_SIZE)));
        rig.testChannel().capacity(0);

        final CompletableFuture<@Nullable Void> flood =
                rig.sockets().flood(NettyEngineReadPauseSupport.FLOOD_SIZE, NettyEngineReadPauseSupport::ping);
        NettyEngineReadPauseSupport.awaitReadPaused(rig);

        final int capFrames = NettyEngineReadPauseSupport.MAX_FRAME_SIZE / NettyEngineReadPauseSupport.PING_FRAME;
        softly.assertThat(flood.isDone()).isFalse();
        softly.assertThat(rig.sockets().flooded())
                .isBetween(capFrames - 100, capFrames + NettyEngineReadPauseSupport.SOCKET_SLACK);
        softly.assertThat(rig.sockets().flooded()).isLessThan(2925 - 100);
        softly.assertAll();
    }
}
