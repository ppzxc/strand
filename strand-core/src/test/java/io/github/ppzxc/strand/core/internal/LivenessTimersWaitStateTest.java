package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.await;
import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.ping;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class LivenessTimersWaitStateTest {

    static final long ACK_TIMEOUT = 1000;
    static final long AUTH_TIMEOUT = 5000;
    static final long IDLE_INTERVAL = 3000;
    final LivenessTimers timers = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, IDLE_INTERVAL);

    @Test
    void hasPingIgnoresOtherKinds() {
        final SoftAssertions softly = new SoftAssertions();
        await(timers, Kind.HELLO);
        await(timers, Kind.AUTH);

        softly.assertThat(timers.hasPing()).isFalse();

        await(timers, Kind.PING);

        softly.assertThat(timers.hasPing()).isTrue();
        softly.assertAll();
    }

    @Test
    void hasPingStaysTrueUntilEveryAwaitedPingIsAcked() {
        final SoftAssertions softly = new SoftAssertions();
        timers.await(Kind.PING, ping(1));
        timers.await(Kind.PING, ping(2));
        timers.await(Kind.PING, ping(1));

        timers.ackReceived(Kind.PING, ping(1));
        timers.ackReceived(Kind.PING, ping(2));
        softly.assertThat(timers.hasPing()).isTrue();

        timers.ackReceived(Kind.PING, ping(2));
        softly.assertThat(timers.hasPing()).isTrue();

        timers.ackReceived(Kind.PING, ping(1));
        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertAll();
    }

    @Test
    void startingAnUnknownWaitChangesNothing() {
        final long waitId = await(timers, Kind.HELLO);
        timers.ackReceived(Kind.HELLO, null);

        timers.started(waitId, 0);
        timers.started(waitId + 100, 0);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void clearDropsEveryWait() {
        final SoftAssertions softly = new SoftAssertions();
        final long waitId = await(timers, Kind.PING);
        timers.started(waitId, 0);
        timers.started(await(timers, Kind.HELLO), 0);

        timers.clear();

        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
        timers.started(waitId, 0);
        softly.assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
        softly.assertAll();
    }

    @Test
    void everyWaitStartsAfterOthersWereEndedInAnyOrder() {
        final SoftAssertions softly = new SoftAssertions();
        final long[] ids = new long[9];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = timers.await(Kind.PING, ping(i));
        }
        timers.ackReceived(Kind.PING, ping(0));
        timers.ackReceived(Kind.PING, ping(4));
        timers.ackReceived(Kind.PING, ping(8));
        for (int i = ids.length - 1; i >= 0; i--) {
            timers.started(ids[i], 10L * i);
        }

        softly.assertThat(timers.expiry(1010)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(1011)).isEqualTo(Expiry.UNRESPONSIVE);
        for (final int i : new int[] {1, 2, 3, 5, 6, 7}) {
            timers.ackReceived(Kind.PING, ping(i));
        }
        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertAll();
    }

    @Test
    void noExpiryIsJudgedAfterTheConnectionEnded() {
        final SoftAssertions softly = new SoftAssertions();
        timers.authWaitStarted(0);
        timers.started(await(timers, Kind.HELLO), 0);

        timers.clear();

        softly.assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertAll();
    }
}
