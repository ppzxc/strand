package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.await;
import static io.github.ppzxc.strand.core.internal.LivenessTimersFixture.ping;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class LivenessTimersAckWaitTest {

    final LivenessTimers timers = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, IDLE_INTERVAL);
    static final long ACK_TIMEOUT = 1000;
    static final long AUTH_TIMEOUT = 5000;
    static final long IDLE_INTERVAL = 3000;

    @ParameterizedTest
    @EnumSource(Kind.class)
    void waitExpiresOnlyAfterTheDeadline(final Kind kind) {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(await(timers, kind), 100);

        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT - 1)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT + 1)).isEqualTo(Expiry.UNRESPONSIVE);
        softly.assertAll();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void waitNotYetHandedOverNeverExpires(final Kind kind) {
        await(timers, kind);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void waitStartedLaterCountsFromItsOwnStart() {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(await(timers, Kind.HELLO), 0);
        timers.ackReceived(Kind.HELLO, null);
        timers.started(await(timers, Kind.AUTH), 500);

        softly.assertThat(timers.expiry(500 + ACK_TIMEOUT)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(500 + ACK_TIMEOUT + 1)).isEqualTo(Expiry.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void ackEndsTheOldestWaitOfTheSameKind() {
        final SoftAssertions softly = new SoftAssertions();
        final long first = timers.await(Kind.PING, ping(1));
        final long second = timers.await(Kind.PING, ping(1));
        timers.started(first, 0);
        timers.started(second, 600);

        timers.ackReceived(Kind.PING, ping(1));

        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(1601)).isEqualTo(Expiry.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void pingAckMustMatchThePayload() {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(timers.await(Kind.PING, ping(1)), 0);

        timers.ackReceived(Kind.PING, ping(2));

        softly.assertThat(timers.hasPing()).isTrue();
        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);

        timers.ackReceived(Kind.PING, ping(1));

        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertAll();
    }

    @Test
    void helloAndPingWaitsAreIndependent() {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(await(timers, Kind.HELLO), 0);
        timers.started(await(timers, Kind.PING), 0);

        timers.ackReceived(Kind.PING, ping(1));

        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);

        timers.ackReceived(Kind.HELLO, null);

        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.NONE);
        softly.assertAll();
    }

    @Test
    void ackOfAnotherKindEndsNothing() {
        timers.started(await(timers, Kind.AUTH), 0);

        timers.ackReceived(Kind.HELLO, null);
        timers.ackReceived(Kind.PING, ping(1));

        assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);
    }

    @Test
    void ackArrivingBeforeTheFrameIsHandedOverEndsTheWait() {
        final long waitId = await(timers, Kind.HELLO);

        timers.ackReceived(Kind.HELLO, null);
        timers.started(waitId, 0);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void startingAWaitTwiceKeepsTheFirstDeadline() {
        final long waitId = await(timers, Kind.HELLO);
        timers.started(waitId, 0);
        timers.started(waitId, 900);

        assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);
    }
}
