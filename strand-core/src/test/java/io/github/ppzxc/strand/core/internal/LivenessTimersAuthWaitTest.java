package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.await;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class LivenessTimersAuthWaitTest {

    static final long ACK_TIMEOUT = 1000;
    static final long AUTH_TIMEOUT = 5000;
    static final long IDLE_INTERVAL = 3000;
    final LivenessTimers timers = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, IDLE_INTERVAL);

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
        timers.started(await(timers, Kind.HELLO), 0);
        timers.authWaitStarted(0);

        assertThat(timers.expiry(AUTH_TIMEOUT + 1)).isEqualTo(Expiry.UNAUTHENTICATED);
    }
}
