package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.internal.LivenessTimers.Expiry;
import io.github.ppzxc.strand.core.internal.LivenessTimers.Kind;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@NullMarked
class LivenessTimersTest {

    private static final long ACK_TIMEOUT = 1000;

    private static final long AUTH_TIMEOUT = 5000;
    private static final long IDLE_INTERVAL = 3000;

    private final LivenessTimers timers = new LivenessTimers(ACK_TIMEOUT, AUTH_TIMEOUT, IDLE_INTERVAL);

    private static byte[] ping(final int tag) {
        return new byte[] {0, 0, 0, 0, 0, 0, 0, (byte) tag};
    }

    private long await(final Kind kind) {
        return timers.await(kind, kind == Kind.PING ? ping(1) : null);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void waitExpiresOnlyAfterTheDeadline(final Kind kind) {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(await(kind), 100);

        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT - 1)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT)).isEqualTo(Expiry.NONE);
        softly.assertThat(timers.expiry(100 + ACK_TIMEOUT + 1)).isEqualTo(Expiry.UNRESPONSIVE);
        softly.assertAll();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void waitNotYetHandedOverNeverExpires(final Kind kind) {
        await(kind);

        assertThat(timers.expiry(Long.MAX_VALUE)).isEqualTo(Expiry.NONE);
    }

    @Test
    void waitStartedLaterCountsFromItsOwnStart() {
        final SoftAssertions softly = new SoftAssertions();
        timers.started(await(Kind.HELLO), 0);
        timers.ackReceived(Kind.HELLO, null);
        timers.started(await(Kind.AUTH), 500);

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
        timers.started(await(Kind.HELLO), 0);
        timers.started(await(Kind.PING), 0);

        timers.ackReceived(Kind.PING, ping(1));

        softly.assertThat(timers.hasPing()).isFalse();
        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.UNRESPONSIVE);

        timers.ackReceived(Kind.HELLO, null);

        softly.assertThat(timers.expiry(1001)).isEqualTo(Expiry.NONE);
        softly.assertAll();
    }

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
