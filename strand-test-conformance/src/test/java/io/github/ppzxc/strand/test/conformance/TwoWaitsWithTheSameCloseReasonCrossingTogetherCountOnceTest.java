package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TwoWaitsWithTheSameCloseReasonCrossingTogetherCountOnceTest {

    @Test
    void twoWaitsWithTheSameCloseReasonCrossingTogetherCountOnce() {
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START, AckWaitsCases.pingStart("1111111111111111"), AckWaitsCases.advance(1500));

        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(vector)).isEqualTo(1);
    }

    @Test
    void authAckReceivedThroughMarksTheStepsFromTheOneThatCarriesIt() {
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsCases.recv(AckWaitsTest.PREFACE),
                AckWaitsCases.recv(AckWaitsTest.AUTH_ACK),
                AckWaitsCases.advance(1));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(false, true, true);
    }

    @Test
    void anAuthFrameWithoutTheAckFlagIsNotAnAuthAck() {
        final JsonObject vector =
                AckWaitsCases.limit1000(AckWaitsCases.recv(AckWaitsTest.AUTH_FRAME), AckWaitsCases.advance(1));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(false, false);
    }
}
