package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineClosedFinishTest extends NettyEngineClosedFinishWork2 {
    @Test
    void afterClosedTheConnectionEndsAtTheDefaultLimitEvenIfThePeerNeverHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning());
        closeAndAwaitClosed();
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        softly.assertThat(ended().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void theLimitCountsFromTheMomentClosedWasProducedAndNotFromWhenTheEngineStarted()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyEngineRig.client(tuning());
        rig.tick(LIMIT_MS * 2);
        closeAndAwaitClosed();
        rig.tick(LIMIT_MS - 1);
        assertThat(rig.closed()).isFalse();

        rig.tick(1);
        ended();
    }

    @Test
    void theLimitFollowsTheConfiguredCloseFinishDeadline()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyEngineRig.client(tuning().closeFinish(Duration.ofMillis(200)));
        closeAndAwaitClosed();
        rig.tick(199);
        assertThat(rig.closed()).isFalse();

        rig.tick(1);
        ended();
    }

    @Test
    void ifTheWriteStaysBlockedAfterAnErrorCloseTheSameLimitEndsTheConnection()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning());
        rig.writeCapacity(0);
        rig.tick(IDLE_INTERVAL_MS);
        rig.tick(ACK_TIMEOUT_MS + 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void ifThePeersCloseIsRepliedToWhileTheWriteIsBlockedTheSameLimitEndsTheConnection()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning());
        rig.writeCapacity(0);
        rig.peerClose(0);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(LIMIT_MS - 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.tick(1);
        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void aVeryLargeLimitDoesNotOverflowAndTheConnectionStaysUntilThePeerHangsUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyEngineRig.Tuning tuning = tuning();
        tuning.closeFinishNanos = Long.MAX_VALUE;
        rig = NettyEngineRig.client(tuning);
        closeAndAwaitClosed();

        rig.tick(LIMIT_MS * 10);
        softly.assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();
        softly.assertThat(ended().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void ifThePeerHangsUpBeforeTheLimitTheConnectionEndsAtOnce()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning());
        closeAndAwaitClosed();
        softly.assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();

        softly.assertThat(ended().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void aBlockedWriteThatClearsBeforeTheLimitStillLetsTheConnectionEndOnThePeersHangUp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning());
        rig.writeCapacity(0);
        rig.tick(IDLE_INTERVAL_MS);
        rig.tick(ACK_TIMEOUT_MS + 1);
        softly.assertThat(rig.closed()).isFalse();

        rig.addWriteCapacity(PLENTY);
        rig.peerHangsUp();

        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
        softly.assertAll();
    }
}
