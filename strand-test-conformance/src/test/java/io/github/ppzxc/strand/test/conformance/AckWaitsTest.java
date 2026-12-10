package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class AckWaitsTest {

    static final String PREFACE = "c0de535452300000";
    static final String PING_ACK_0102 = "00000018000201000000000000000000" + "00000000" + "0102030405060708";
    static final String PING_START = AckWaitsCases.pingStart("0102030405060708");
    static final String ZERO_STREAM = "0000000000000000";
    static final String ZERO_AUTH_FIELD = "0000";
    static final String AUTH_ACK = "00000010" + "0005" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;
    static final String AUTH_FRAME =
            "00000012" + "0005" + "00" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD + "0141";
    static final String CLIENT_AUTH_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"AUTH\",\"mechanism\":\"A\"}],\"events\":[]}";
    static final String HELLO_ACK_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}],\"events\":[]}";

    @Test
    void ackWaitIsCountedFromTheStepThatStartsIt() {

        final JsonObject vector =
                AckWaitsCases.limit1000(AckWaitsCases.advance(500), PING_START, AckWaitsCases.advance(500));

        Assertions.assertAll(
                "ACK wait begins at the ping and remains below its deadline",
                () -> AckWaitsSamples.assertElapsed(vector, 500L),
                () -> AckWaitsSamples.assertLimitIs(vector, false));
    }

    @Test
    void ackWaitEndsWhenTheAckIsReceived() {

        final JsonObject vector = AckWaitsCases.limit1000(
                PING_START, AckWaitsCases.advance(999), AckWaitsCases.recv(PING_ACK_0102), AckWaitsCases.advance(1));

        Assertions.assertAll(
                "receiving the ACK ends its wait before the next advance",
                () -> AckWaitsSamples.assertElapsed(vector, 999L),
                () -> AckWaitsSamples.assertLimitIs(vector, false));
    }

    @Test
    void ackWaitReachingTheLimitExactlyIsDetected() {
        assertThat(AckWaits.isAtLimit(
                        AckWaitsCases.limit1000(PING_START, AckWaitsCases.advance(600), AckWaitsCases.advance(400))))
                .isTrue();
    }

    @Test
    void defaultLimitIsUsedWhenConfigIsOmitted() {
        final JsonObject vector = AckWaitsCases.parseVector(
                "{\"setup\":{},\"steps\":[" + PING_START + "," + AckWaitsCases.advance(5000) + "]}");

        assertThat(AckWaits.isAtLimit(vector)).isTrue();
    }

    @Test
    void aFrameLengthThatOverflowsAnIntDoesNotCrashOrHang() {

        for (final String hex : new String[] {"c1de5354" + "5230ffff", "7ffffffc" + "00020100"}) {
            final JsonObject vector =
                    AckWaitsCases.limit1000(PING_START, AckWaitsCases.recv(hex), AckWaitsCases.advance(1000));

            assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
        }
    }

    @Test
    void aPrefaceWithReservedBytesIsSkippedAndTheFramesAfterItAreRead() {
        final String helloAck = "00000010" + "0001" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;
        final String helloStart = "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\"}],\"events\":[]}";
        final JsonObject vector = AckWaitsCases.limit1000(
                helloStart,
                AckWaitsCases.advance(999),
                AckWaitsCases.recv("c0de53545230ffff" + helloAck),
                AckWaitsCases.advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(999L);
    }

    @Test
    void anAckSplitAcrossRecvStepsEndsTheWaitOnceItIsComplete() {
        final String head = PING_ACK_0102.substring(0, 10);
        final String tail = PING_ACK_0102.substring(10);
        final JsonObject vector = AckWaitsCases.limit1000(
                PING_START,
                AckWaitsCases.recv(head),
                AckWaitsCases.advance(500),
                AckWaitsCases.recv(tail),
                AckWaitsCases.advance(500));

        Assertions.assertAll(
                "the split ACK ends the original wait before the second half deadline",
                () -> AckWaitsSamples.assertElapsed(vector, 500L),
                () -> AckWaitsSamples.assertLimitIs(vector, false));
    }

    @Test
    void bytesInsideAPayloadAreNotReadAsAFrameHeader() {

        final String fakeAck = "0002010000000000";
        final String frame =
                "00000018" + "0063" + "00" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD + fakeAck;
        final JsonObject vector = AckWaitsCases.limit1000(
                PING_START,
                AckWaitsCases.recv(frame.substring(0, 12)),
                AckWaitsCases.recv(frame.substring(12)),
                AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }
}
