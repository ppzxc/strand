package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class LivenessTimersTest extends LivenessTimersPart2 {
    @Override
    boolean isLivenessTimersPart2() {
        return true;
    }

    @Test
    void noExpiryIsJudgedAfterTheConnectionEnded() {
        final SoftAssertions softly = new SoftAssertions();
        timers.authWaitStarted(0);
        timers.started(await(Kind.HELLO), 0);

        timers.clear();

        softly.assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertAll();
    }

    @Test
    void noIdlePingIsJudgedAfterTheConnectionEnded() {
        timers.clear();

        assertThat(timers.idlePing(Long.MAX_VALUE)).isEmpty();
    }
}
