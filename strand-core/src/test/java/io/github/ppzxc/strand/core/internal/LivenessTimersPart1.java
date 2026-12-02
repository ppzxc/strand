package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class LivenessTimersPart1 extends LivenessTimersPart0 {

    @Test
    void ackOfAnotherKindEndsNothing() {
        timers.started(await(Kind.AUTH), 0);

        timers.ackReceived(Kind.HELLO, null);
        timers.ackReceived(Kind.PING, ping(1));

        assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);
    }

    @Test
    void ackArrivingBeforeTheFrameIsHandedOverEndsTheWait() {
        final long waitId = await(Kind.HELLO);

        timers.ackReceived(Kind.HELLO, null);
        timers.started(waitId, 0);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void startingAWaitTwiceKeepsTheFirstDeadline() {
        final long waitId = await(Kind.HELLO);
        timers.started(waitId, 0);
        timers.started(waitId, 900);

        assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);
    }

    @Test
    void hasPingIgnoresOtherKinds() {
        final SoftAssertions softly = new SoftAssertions();
        await(Kind.HELLO);
        await(Kind.AUTH);

        softly.assertThat(timers.hasPing()).isFalse();

        await(Kind.PING);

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
        final long waitId = await(Kind.HELLO);
        timers.ackReceived(Kind.HELLO, null);

        timers.started(waitId, 0);
        timers.started(waitId + 100, 0);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void clearDropsEveryWait() {
        final SoftAssertions softly = new SoftAssertions();
        final long waitId = await(Kind.PING);
        timers.started(waitId, 0);
        timers.started(await(Kind.HELLO), 0);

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

    @Override
    boolean isLivenessTimersPart0() {
        return true;
    }

    abstract boolean isLivenessTimersPart1();
}
