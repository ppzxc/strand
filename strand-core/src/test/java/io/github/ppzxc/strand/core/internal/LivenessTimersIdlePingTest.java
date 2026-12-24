package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.await;
import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.ping;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class LivenessTimersIdlePingTest {

    static final long ACK_TIMEOUT = 1000;
    static final long AUTH_TIMEOUT = 5000;
    static final long IDLE_INTERVAL = 3000;
    final LivenessTimers timers = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, IDLE_INTERVAL);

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
        await(timers, Kind.PING);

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

    @Test
    void noIdlePingIsJudgedAfterTheConnectionEnded() {
        timers.clear();

        assertThat(timers.idlePing(Long.MAX_VALUE)).isEmpty();
    }
}
