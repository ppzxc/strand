package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class AnAckDeliveredInABinaryMessageEndsTheWaitTest {

    @Test
    void anAckDeliveredInABinaryMessageEndsTheWait() {
        final JsonObject vector = AckWaitsCases.websocketLimit1000(
                AckWaitsTest.PING_START,
                AckWaitsCases.advance(999),
                AckWaitsCases.recvMessage("binary", AckWaitsTest.PING_ACK_0102),
                AckWaitsCases.advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(999L);
    }

    @Test
    void aTextMessageDoesNotEndTheWait() {
        final JsonObject vector = AckWaitsCases.websocketLimit1000(
                AckWaitsTest.PING_START,
                AckWaitsCases.recvMessage("text", AckWaitsTest.PING_ACK_0102),
                AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aSecondPingDoesNotResetTheFirstPingsWait() {
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START,
                AckWaitsCases.advance(600),
                AckWaitsCases.pingStart("1111111111111111"),
                AckWaitsCases.advance(400));

        Assertions.assertAll(
                "a second ping does not reset the first ping deadline",
                () -> AckWaitsSamples.assertElapsed(vector, 600L, 1000L, 400L),
                () -> AckWaitsSamples.assertLimitIs(vector, true));
    }

    @Test
    void aPingAckEndsOnlyTheWaitWithTheSamePayload() {
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START,
                AckWaitsCases.pingStart("1111111111111111"),
                AckWaitsCases.recv(AckWaitsTest.PING_ACK_0102),
                AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aPingAckShorterThanARealPingFrameDoesNotEndTheWait() {

        final String shortAck = "00000014" + "0002" + "01" + "00" + AckWaitsTest.ZERO_STREAM
                + AckWaitsTest.ZERO_AUTH_FIELD + AckWaitsTest.ZERO_AUTH_FIELD + "01020304";
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START, AckWaitsCases.recv(shortAck), AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aDisconnectCancelsTheOpenWaits() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START, AckWaitsCases.advance(600), disconnect, AckWaitsCases.advance(400));

        Assertions.assertAll(
                "disconnect cancels the wait before its timeout",
                () -> AckWaitsSamples.assertElapsed(vector, 600L),
                () -> AckWaitsSamples.assertLimitIs(vector, false));
    }

    @Test
    void aCloseStepDoesNotCancelTheOpenWaits() {

        final String close = "{\"kind\":\"close\",\"error_code\":\"NO_ERROR\",\"send\":[],\"events\":[]}";
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsTest.PING_START, AckWaitsCases.advance(600), close, AckWaitsCases.advance(400));

        assertThat(AckWaits.isAtLimit(vector)).isTrue();
    }

    @Test
    void aPingWithAnUnknownPayloadIsEndedByAnyPingAck() {
        final String keepalive = "{\"kind\":\"advance\",\"ms\":1,\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject vector = AckWaitsCases.limit1000(
                keepalive, AckWaitsCases.recv(AckWaitsTest.PING_ACK_0102), AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1L);
    }
}
