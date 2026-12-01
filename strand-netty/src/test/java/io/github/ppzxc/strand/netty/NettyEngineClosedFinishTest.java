package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineClosedFinishTest {
    private static final long LIMIT_MS = 5000;
    private static final long ACK_TIMEOUT_MS = 1000;
    private static final long IDLE_INTERVAL_MS = 3000;
    private static final long UNRESPONSIVE_CODE = 6;
    private static final long PLENTY = 1_000_000;

    private @Nullable NettyEngineRig rig;

    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    private static NettyEngineRig.Tuning tuning() {
        return new NettyEngineRig.Tuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS));
    }

    private CloseNotice ended() throws InterruptedException, ExecutionException, TimeoutException {
        return Objects.requireNonNull(rig).closeNotice();
    }

    private void closeAndAwaitClosed() throws InterruptedException, ExecutionException, TimeoutException {
        Objects.requireNonNull(rig).closeConnection();
        Objects.requireNonNull(rig).awaitPeerEnded();
    }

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
