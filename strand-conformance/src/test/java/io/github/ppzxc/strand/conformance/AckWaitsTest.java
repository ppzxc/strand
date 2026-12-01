package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class AckWaitsTest {

    private static final String PREFACE = "c0de535452300000";
    private static final String PING_ACK_0102 = "00000018000201000000000000000000" + "00000000" + "0102030405060708";
    private static final String PING_START = pingStart("0102030405060708");
    private static final String ZERO_STREAM = "0000000000000000";
    private static final String ZERO_AUTH_FIELD = "0000";
    private static final String AUTH_ACK =
            "00000010" + "0005" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;
    private static final String AUTH_FRAME =
            "00000012" + "0005" + "00" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD + "0141";
    private static final String CLIENT_AUTH_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"AUTH\",\"mechanism\":\"A\"}],\"events\":[]}";
    private static final String HELLO_ACK_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}],\"events\":[]}";

    private static JsonObject parseVector(final String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String pingStart(final String payload) {
        return "{\"kind\":\"ping\",\"payload\":\"" + payload + "\"," + "\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
    }

    private static String advance(final long stepMillis) {
        return "{\"kind\":\"advance\",\"ms\":" + stepMillis + ",\"send\":[],\"events\":[]}";
    }

    private static String recv(final String hex) {
        return "{\"kind\":\"recv\",\"hex\":\"" + hex + "\",\"send\":[],\"events\":[]}";
    }

    private static String recvMessage(final String opcode, final String hex) {
        return "{\"kind\":\"recv_message\",\"opcode\":\"" + opcode + "\",\"hex\":\"" + hex
                + "\",\"send\":[],\"events\":[]}";
    }

    private static JsonObject limit1000(final String... steps) {
        return parseVector(
                "{\"setup\":{\"config\":{\"ack_timeout_ms\":1000}},\"steps\":[" + String.join(",", steps) + "]}");
    }

    private static JsonObject websocketLimit1000(final String... steps) {
        return parseVector("{\"setup\":{\"transport\":\"websocket\",\"config\":{\"ack_timeout_ms\":1000}},"
                + "\"steps\":[" + String.join(",", steps) + "]}");
    }

    @Test
    void ackWaitIsCountedFromTheStepThatStartsIt() {

        final JsonObject vector = limit1000(advance(500), PING_START, advance(500));

        Assertions.assertAll(
                "ACK wait begins at the ping and remains below its deadline",
                () -> assertElapsed(vector, 500L),
                () -> assertLimitIs(vector, false));
    }

    @Test
    void ackWaitEndsWhenTheAckIsReceived() {

        final JsonObject vector = limit1000(PING_START, advance(999), recv(PING_ACK_0102), advance(1));

        Assertions.assertAll(
                "receiving the ACK ends its wait before the next advance",
                () -> assertElapsed(vector, 999L),
                () -> assertLimitIs(vector, false));
    }

    @Test
    void ackWaitReachingTheLimitExactlyIsDetected() {
        assertThat(AckWaits.isAtLimit(limit1000(PING_START, advance(600), advance(400))))
                .isTrue();
    }

    @Test
    void defaultLimitIsUsedWhenConfigIsOmitted() {
        final JsonObject vector = parseVector("{\"setup\":{},\"steps\":[" + PING_START + "," + advance(5000) + "]}");

        assertThat(AckWaits.isAtLimit(vector)).isTrue();
    }

    @Test
    void aFrameLengthThatOverflowsAnIntDoesNotCrashOrHang() {

        for (final String hex : new String[] {"c1de5354" + "5230ffff", "7ffffffc" + "00020100"}) {
            final JsonObject vector = limit1000(PING_START, recv(hex), advance(1000));

            assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
        }
    }

    @Test
    void aPrefaceWithReservedBytesIsSkippedAndTheFramesAfterItAreRead() {
        final String helloAck = "00000010" + "0001" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD;
        final String helloStart = "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\"}],\"events\":[]}";
        final JsonObject vector = limit1000(helloStart, advance(999), recv("c0de53545230ffff" + helloAck), advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(999L);
    }

    @Test
    void anAckSplitAcrossRecvStepsEndsTheWaitOnceItIsComplete() {
        final String head = PING_ACK_0102.substring(0, 10);
        final String tail = PING_ACK_0102.substring(10);
        final JsonObject vector = limit1000(PING_START, recv(head), advance(500), recv(tail), advance(500));

        Assertions.assertAll(
                "the split ACK ends the original wait before the second half deadline",
                () -> assertElapsed(vector, 500L),
                () -> assertLimitIs(vector, false));
    }

    @Test
    void bytesInsideAPayloadAreNotReadAsAFrameHeader() {

        final String fakeAck = "0002010000000000";
        final String frame =
                "00000018" + "0063" + "00" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD + fakeAck;
        final JsonObject vector =
                limit1000(PING_START, recv(frame.substring(0, 12)), recv(frame.substring(12)), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void anAckDeliveredInABinaryMessageEndsTheWait() {
        final JsonObject vector =
                websocketLimit1000(PING_START, advance(999), recvMessage("binary", PING_ACK_0102), advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(999L);
    }

    @Test
    void aTextMessageDoesNotEndTheWait() {
        final JsonObject vector = websocketLimit1000(PING_START, recvMessage("text", PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aSecondPingDoesNotResetTheFirstPingsWait() {
        final JsonObject vector = limit1000(PING_START, advance(600), pingStart("1111111111111111"), advance(400));

        Assertions.assertAll(
                "a second ping does not reset the first ping deadline",
                () -> assertElapsed(vector, 600L, 1000L, 400L),
                () -> assertLimitIs(vector, true));
    }

    @Test
    void aPingAckEndsOnlyTheWaitWithTheSamePayload() {
        final JsonObject vector =
                limit1000(PING_START, pingStart("1111111111111111"), recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aPingAckShorterThanARealPingFrameDoesNotEndTheWait() {

        final String shortAck =
                "00000014" + "0002" + "01" + "00" + ZERO_STREAM + ZERO_AUTH_FIELD + ZERO_AUTH_FIELD + "01020304";
        final JsonObject vector = limit1000(PING_START, recv(shortAck), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aDisconnectCancelsTheOpenWaits() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final JsonObject vector = limit1000(PING_START, advance(600), disconnect, advance(400));

        Assertions.assertAll(
                "disconnect cancels the wait before its timeout",
                () -> assertElapsed(vector, 600L),
                () -> assertLimitIs(vector, false));
    }

    @Test
    void aCloseStepDoesNotCancelTheOpenWaits() {

        final String close = "{\"kind\":\"close\",\"error_code\":\"NO_ERROR\",\"send\":[],\"events\":[]}";
        final JsonObject vector = limit1000(PING_START, advance(600), close, advance(400));

        assertThat(AckWaits.isAtLimit(vector)).isTrue();
    }

    @Test
    void aPingWithAnUnknownPayloadIsEndedByAnyPingAck() {
        final String keepalive = "{\"kind\":\"advance\",\"ms\":1,\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject vector = limit1000(keepalive, recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1L);
    }

    @Test
    void anAckReceivedInAStepDoesNotEndTheWaitThatTheSameStepStarts() {
        final String ackThenPing =
                "{\"kind\":\"recv\",\"hex\":\"" + PING_ACK_0102 + "\",\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject vector = limit1000(ackThenPing, advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aClosedEventEndsTheOpenWaitsAfterItsStep() {
        final String closing = "{\"kind\":\"advance\",\"ms\":500,\"send\":[],\"events\":[{\"event\":\"closed\"}]}";
        final JsonObject vector = limit1000(PING_START, closing, advance(500));

        Assertions.assertAll(
                "closed event ends the wait after the closing step",
                () -> assertElapsed(vector, 500L),
                () -> assertLimitIs(vector, false));
    }

    @Test
    void aDisconnectStartsANewByteStream() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final String head = PING_ACK_0102.substring(0, 10);
        final JsonObject vector = limit1000(recv(head), disconnect, PING_START, recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).isEmpty();
    }

    private static JsonObject authLimit(final long ackMs, final long authMs, final String... steps) {
        return parseVector("{\"setup\":{\"config\":{\"ack_timeout_ms\":" + ackMs + ",\"auth_timeout_ms\":" + authMs
                + "}},\"steps\":[" + String.join(",", steps) + "]}");
    }

    @Test
    void aClientAuthStartsAnAckWaitThatAuthAckEnds() {
        final JsonObject open = authLimit(1000, 99_999, CLIENT_AUTH_START, advance(999));
        final JsonObject ended = authLimit(1000, 99_999, CLIENT_AUTH_START, advance(500), recv(AUTH_ACK), advance(500));

        Assertions.assertAll(
                "client authentication ACK ends the ACK wait it started",
                () -> assertStartsAnyWait(open, true),
                () -> assertElapsed(open, 999L),
                () -> assertElapsed(ended, 500L));
    }

    @Test
    void aClientAuthWaitUsesTheAckTimeoutLimit() {
        Assertions.assertAll(
                "client authentication uses the ACK timeout",
                () -> assertLimitIs(authLimit(1000, 99_999, CLIENT_AUTH_START, advance(1000)), true),
                () -> assertLimitIs(authLimit(99_999, 1000, CLIENT_AUTH_START, advance(1000)), false));
    }

    @Test
    void aServerHelloAckStartsAnAuthWaitWithItsOwnLimitThatAnAuthFrameEnds() {
        final JsonObject open = authLimit(99_999, 1000, HELLO_ACK_START, advance(600), advance(400));
        final JsonObject ended = authLimit(99_999, 1000, HELLO_ACK_START, advance(600), recv(AUTH_FRAME), advance(400));

        Assertions.assertAll(
                "server hello starts an auth wait with its own timeout",
                () -> assertStartsAuthWait(open, true),
                () -> assertLimitIs(open, true),
                () -> assertElapsed(ended, 600L),
                () -> assertLimitIs(authLimit(1000, 99_999, HELLO_ACK_START, advance(1000)), false));
    }

    @Test
    void theAuthWaitDefaultLimitDiffersFromTheAckWaitDefault() {
        final JsonObject vector =
                parseVector("{\"setup\":{},\"steps\":[" + HELLO_ACK_START + "," + advance(5000) + "]}");

        Assertions.assertAll(
                "the default auth wait expires after five seconds, not one",
                () -> assertLimitIs(vector, false),
                () -> assertLimitIs(
                        parseVector("{\"setup\":{},\"steps\":[" + HELLO_ACK_START + "," + advance(10_000) + "]}"),
                        true));
    }

    @Test
    void twoWaitsCrossingTheirLimitsInOneAdvanceAreDetected() {
        final JsonObject both = authLimit(1000, 1000, helloAckAndHelloStart(), advance(1500));
        final JsonObject apart = authLimit(1000, 3000, helloAckAndHelloStart(), advance(1500));

        Assertions.assertAll(
                "both waits count separately only when their limits cross together",
                () -> assertMaxLimitsCrossed(both, 2),
                () -> assertMaxLimitsCrossed(apart, 1));
    }

    @Test
    void twoWaitsWithTheSameCloseReasonCrossingTogetherCountOnce() {
        final JsonObject vector = limit1000(PING_START, pingStart("1111111111111111"), advance(1500));

        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(vector)).isEqualTo(1);
    }

    private static void assertElapsed(final JsonObject vector, final Long... expected) {
        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(expected);
    }

    private static void assertLimitIs(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.isAtLimit(vector)).isEqualTo(expected);
    }

    private static void assertStartsAnyWait(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.startsAnyWait(vector)).isEqualTo(expected);
    }

    private static void assertStartsAuthWait(final JsonObject vector, final boolean expected) {
        assertThat(AckWaits.startsAuthWait(vector)).isEqualTo(expected);
    }

    private static void assertMaxLimitsCrossed(final JsonObject vector, final int expected) {
        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(vector)).isEqualTo(expected);
    }

    private static String helloAckAndHelloStart() {
        return "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]},"
                + "{\"type\":\"HELLO\"}],\"events\":[]}";
    }

    @Test
    void authAckReceivedThroughMarksTheStepsFromTheOneThatCarriesIt() {
        final JsonObject vector = limit1000(recv(PREFACE), recv(AUTH_ACK), advance(1));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(false, true, true);
    }

    @Test
    void anAuthFrameWithoutTheAckFlagIsNotAnAuthAck() {
        final JsonObject vector = limit1000(recv(AUTH_FRAME), advance(1));

        assertThat(AuthGate.ackReceivedThrough(vector)).containsExactly(false, false);
    }
}
