package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class LivenessTimersPart2 extends LivenessTimersPart1 {

    @Test
    void authWaitExpiresOnlyAfterTheDeadline() {
        final SoftAssertions softly = new SoftAssertions();
        timers.authWaitStarted(200);

        softly.assertThat(timers.expiry(200 + AUTH_TIMEOUT - 1)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(200 + AUTH_TIMEOUT)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(200 + AUTH_TIMEOUT + 1)).isEqualTo(Expiry.UNAUTHENTICATED);
        softly.assertAll();
    }

    @Test
    void authWaitEndedNoLongerExpires() {
        timers.authWaitStarted(0);
        timers.authWaitEnded();

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void authDeadlineIsJudgedBeforeAckDeadline() {
        timers.started(await(Kind.HELLO), 0);
        timers.authWaitStarted(0);

        assertThat(timers.expiry(AUTH_TIMEOUT + 1)).isEqualTo(Expiry.UNAUTHENTICATED);
    }

    @Test
    void idlePingIsDueOnlyAfterTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        timers.frameReceived(100);

        softly.assertThat(timers.idlePing(100 + IDLE_INTERVAL - 1)).isEmpty();
        softly.assertThat(timers.idlePing(100 + IDLE_INTERVAL)).isNotEmpty();
        softly.assertAll();
    }

    @Test
    void idlePingIsSuppressedWithoutAnIdleInterval() {
        final LivenessTimers off = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, 0);

        assertThat(off.idlePing(Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void idlePingIsSuppressedWhileAPingIsAwaited() {
        final SoftAssertions softly = new SoftAssertions();
        await(Kind.PING);

        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isEmpty();

        timers.ackReceived(Kind.PING, ping(1));

        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isNotEmpty();
        softly.assertAll();
    }

    @Test
    void consecutiveIdlePingsCarryAnIncreasingCounter() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isEqualTo(new byte[] {0, 0, 0, 0, 0, 0, 0, 0});
        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isEqualTo(new byte[] {0, 0, 0, 0, 0, 0, 0, 1});
        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isEqualTo(new byte[] {0, 0, 0, 0, 0, 0, 0, 2});
        softly.assertAll();
    }

    @Test
    void receivingAFrameDelaysTheNextIdlePing() {
        final SoftAssertions softly = new SoftAssertions();
        timers.frameReceived(IDLE_INTERVAL - 1);

        softly.assertThat(timers.idlePing(IDLE_INTERVAL)).isEmpty();
        softly.assertThat(timers.idlePing(2 * IDLE_INTERVAL - 1)).isNotEmpty();
        softly.assertAll();
    }

    @Override
    boolean isLivenessTimersPart1() {
        return true;
    }

    abstract boolean isLivenessTimersPart2();
}
