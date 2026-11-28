package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class EngineClosedFinishTest {
    private static final long LIMIT_MS = 5000;
    private static final long ACK_TIMEOUT_MS = 1000;
    private static final long IDLE_INTERVAL_MS = 3000;
    private static final long UNRESPONSIVE_ERROR_CODE = 6;
    private static final long PLENTY = 1_000_000;

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification =
                    "Each test assigns this rig before helper use; SpotBugs does not model JUnit's per-test lifecycle.")
    @PolicyException(
            rule = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            reason =
                    "Each test assigns this rig before helper use; JUnit-created test instances are not initialized through constructors.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private EngineRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    private static EngineRig.Tuning tuning() {
        return new EngineRig.Tuning()
                .config(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS));
    }

    private void tick(final long ms) {
        rig.advance(Duration.ofMillis(ms));
        rig.settle();
    }

    private boolean alive() {
        return !rig.connection.closed().isDone();
    }

    private CloseNotice ended() throws Exception {
        return rig.fixture.result(rig.connection.closed());
    }

    @Test
    void afterClosedTheConnectionEndsAtTheDefaultLimitEvenIfThePeerNeverHangsUp() throws Exception {
        rig = EngineRig.client(tuning());
        rig.connection.close();
        rig.settle();
        assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
    }

    @Test
    void theLimitCountsFromTheMomentClosedWasProducedAndNotFromWhenTheEngineStarted() throws Exception {
        rig = EngineRig.client(tuning());
        tick(LIMIT_MS * 2);
        rig.connection.close();
        rig.settle();
        tick(LIMIT_MS - 1);
        assertThat(alive()).isTrue();

        tick(1);
        ended();
    }

    @Test
    void theLimitFollowsTheConfiguredCloseFinishDeadline() throws Exception {
        rig = EngineRig.client(tuning().closeFinish(Duration.ofMillis(200)));
        rig.connection.close();
        rig.settle();
        tick(199);
        assertThat(alive()).isTrue();

        tick(1);
        ended();
    }

    @Test
    void ifTheWriteStaysBlockedAfterAnErrorCloseTheSameLimitEndsTheConnection() throws Exception {
        rig = EngineRig.client(tuning());
        rig.client.writeCapacity(0);

        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS + 1);
        assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_ERROR_CODE);
    }

    @Test
    void ifThePeersCloseIsRepliedToWhileTheWriteIsBlockedTheSameLimitEndsTheConnection() throws Exception {
        rig = EngineRig.client(tuning());
        rig.client.writeCapacity(0);
        rig.peer.close(0);
        rig.settle();
        assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
    }

    @Test
    void aVeryLargeLimitDoesNotOverflowAndTheWaitStaysWithinTheIntRange() throws Exception {
        final EngineRig.Tuning tuning = tuning();
        tuning.closeFinishNanos = Long.MAX_VALUE;
        rig = EngineRig.client(tuning);
        rig.connection.close();
        rig.settle();
        assertThat(rig.client.lastAwaitTimeoutMs()).isEqualTo(Integer.MAX_VALUE);

        tick(LIMIT_MS * 10);
        assertThat(alive()).isTrue();
        assertThat(rig.client.lastAwaitTimeoutMs()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void theWaitAfterClosedIsBoundedByTheRemainingLimit() {
        rig = clientClosed();
        assertThat(rig.client.lastAwaitTimeoutMs()).isBetween(LIMIT_MS, LIMIT_MS + 1);

        tick(1000);
        assertThat(rig.client.lastAwaitTimeoutMs()).isBetween(LIMIT_MS - 1000, LIMIT_MS - 1000 + 1);
    }

    private static EngineRig clientClosed() {
        try {
            final EngineRig value = EngineRig.client(tuning());
            value.connection.close();
            value.settle();
            return value;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void ifThePeerHangsUpBeforeTheLimitTheConnectionEndsAtOnce() throws Exception {
        rig = EngineRig.client(tuning());
        rig.connection.close();
        rig.settle();
        assertThat(alive()).isTrue();

        rig.peerHangsUp();

        assertThat(ended().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
    }

    @Test
    void aBlockedWriteThatClearsBeforeTheLimitStillLetsTheConnectionEndOnThePeersHangUp() throws Exception {
        rig = EngineRig.client(tuning());
        rig.client.writeCapacity(0);
        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS + 1);
        assertThat(alive()).isTrue();

        rig.client.addWriteCapacity(PLENTY);
        rig.peerHangsUp();

        final CloseNotice notice = ended();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_ERROR_CODE);
    }
}
