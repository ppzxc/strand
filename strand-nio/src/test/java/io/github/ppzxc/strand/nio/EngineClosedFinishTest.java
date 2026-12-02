package io.github.ppzxc.strand.nio;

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
class EngineClosedFinishTest extends EngineClosedFinishFixture {
    @Test
    void afterClosedTheConnectionEndsAtTheDefaultLimitEvenIfThePeerNeverHangsUp()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        softly.assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        softly.assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void theLimitCountsFromTheMomentClosedWasProducedAndNotFromWhenTheEngineStarted()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.client(tuning());
        tick(LIMIT_MS * 2);
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        tick(LIMIT_MS - 1);
        assertThat(alive()).isTrue();

        tick(1);
        ended();
    }

    @Test
    void theLimitFollowsTheConfiguredCloseFinishDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.client(tuning().closeFinish(Duration.ofMillis(200)));
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        tick(199);
        assertThat(alive()).isTrue();

        tick(1);
        ended();
    }

    @Test
    void ifTheWriteStaysBlockedAfterAnErrorCloseTheSameLimitEndsTheConnection()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().passageControl().writes().writeCapacity(0);

        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS + 1);
        softly.assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        softly.assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    @Test
    void ifThePeersCloseIsRepliedToWhileTheWriteIsBlockedTheSameLimitEndsTheConnection()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().passageControl().writes().writeCapacity(0);
        rig.controls().peerWire().close(0);
        rig.controls().driver().settle();
        softly.assertThat(alive()).isTrue();

        tick(LIMIT_MS - 1);
        softly.assertThat(alive()).isTrue();

        tick(1);
        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void aVeryLargeLimitDoesNotOverflowAndTheWaitStaysWithinTheIntRange()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final EngineRigTuning tuning = tuning();
        tuning.closeFinishNanos = Long.MAX_VALUE;
        rig = EngineRigFactory.client(tuning);
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isEqualTo(Integer.MAX_VALUE);

        tick(LIMIT_MS * 10);
        softly.assertThat(alive()).isTrue();
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isEqualTo(Integer.MAX_VALUE);
        softly.assertAll();
    }

    @Test
    void theWaitAfterClosedIsBoundedByTheRemainingLimit() {
        final SoftAssertions softly = new SoftAssertions();
        rig = clientClosed();
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isBetween(LIMIT_MS, LIMIT_MS + 1);

        tick(1000);
        softly.assertThat(rig.controls().passageControl().state().lastAwaitTimeoutMs())
                .isBetween(LIMIT_MS - 1000, LIMIT_MS - 1000 + 1);
        softly.assertAll();
    }

    @Test
    void ifThePeerHangsUpBeforeTheLimitTheConnectionEndsAtOnce()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().connectionControl().close();
        rig.controls().driver().settle();
        softly.assertThat(alive()).isTrue();

        rig.controls().peerWire().hangup();

        softly.assertThat(ended().kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        softly.assertAll();
    }

    @Test
    void aBlockedWriteThatClearsBeforeTheLimitStillLetsTheConnectionEndOnThePeersHangUp()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        rig = EngineRigFactory.client(tuning());
        rig.controls().passageControl().writes().writeCapacity(0);
        tick(IDLE_INTERVAL_MS);
        tick(ACK_TIMEOUT_MS + 1);
        softly.assertThat(alive()).isTrue();

        rig.controls().passageControl().writes().addWriteCapacity(PLENTY);
        rig.controls().peerWire().hangup();

        final CloseNotice notice = ended();
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertThat(notice.errorCode()).isEqualTo(UNRESPONSIVE_CODE);
        softly.assertAll();
    }

    private static EngineRig clientClosed() {
        try {
            final EngineRig value = EngineRigFactory.client(tuning());
            value.controls().connectionControl().close();
            value.controls().driver().settle();
            return value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (IOException | ExecutionException | TimeoutException e) {
            throw new AssertionError(e);
        }
    }
}
