package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyEngineClosedFinishTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void afterClosedTheConnectionEndsAtTheDefaultLimitEvenIfThePeerNeverHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        NettyEngineClosedFinishSupport.closeAndAwaitClosed(rig);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        softly.assertThat(NettyEngineClosedFinishSupport.ended(rig).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void theLimitCountsFromTheMomentClosedWasProducedAndNotFromWhenTheEngineStarted()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS * 2);
        NettyEngineClosedFinishSupport.closeAndAwaitClosed(rig);
        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS - 1);
        assertThat(rig.closed()).isFalse();

        rig.tick(1);
        NettyEngineClosedFinishSupport.ended(rig);
    }

    @Test
    void theLimitFollowsTheConfiguredCloseFinishDeadline()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyEngineRig rig = closeables.track(
                NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning().closeFinish(Duration.ofMillis(200))));
        NettyEngineClosedFinishSupport.closeAndAwaitClosed(rig);
        rig.tick(199);
        assertThat(rig.closed()).isFalse();

        rig.tick(1);
        NettyEngineClosedFinishSupport.ended(rig);
    }

    @Test
    void ifTheWriteStaysBlockedAfterAnErrorCloseTheSameLimitEndsTheConnection()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        rig.writeCapacity(0);
        rig.tick(NettyEngineClosedFinishSupport.IDLE_INTERVAL_MS);
        rig.tick(NettyEngineClosedFinishSupport.ACK_TIMEOUT_MS + 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        final CloseNotice notice = NettyEngineClosedFinishSupport.ended(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(NettyEngineClosedFinishSupport.UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void ifThePeersCloseIsRepliedToWhileTheWriteIsBlockedTheSameLimitEndsTheConnection()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        rig.writeCapacity(0);
        rig.peerClose(0);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        final CloseNotice notice = NettyEngineClosedFinishSupport.ended(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void aVeryLargeLimitDoesNotOverflowAndTheConnectionStaysUntilThePeerHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig.Tuning tuning = NettyEngineClosedFinishSupport.tuning();
        tuning.closeFinishNanos = Long.MAX_VALUE;
        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(tuning));
        NettyEngineClosedFinishSupport.closeAndAwaitClosed(rig);

        rig.tick(NettyEngineClosedFinishSupport.LIMIT_MS * 10);
        softly.assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();
        softly.assertThat(NettyEngineClosedFinishSupport.ended(rig).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void ifThePeerHangsUpBeforeTheLimitTheConnectionEndsAtOnce()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        NettyEngineClosedFinishSupport.closeAndAwaitClosed(rig);
        softly.assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();

        softly.assertThat(NettyEngineClosedFinishSupport.ended(rig).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void aBlockedWriteThatClearsBeforeTheLimitStillLetsTheConnectionEndOnThePeersHangUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig rig = closeables.track(NettyEngineRig.client(NettyEngineClosedFinishSupport.tuning()));
        rig.writeCapacity(0);
        rig.tick(NettyEngineClosedFinishSupport.IDLE_INTERVAL_MS);
        rig.tick(NettyEngineClosedFinishSupport.ACK_TIMEOUT_MS + 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.addWriteCapacity(NettyEngineClosedFinishSupport.PLENTY);
        rig.peerHangsUp();

        final CloseNotice notice = NettyEngineClosedFinishSupport.ended(rig);
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(NettyEngineClosedFinishSupport.UNRESPONSIVE_CODE);
        softly.assertAll();
    }
}
