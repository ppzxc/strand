package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class AckWaitsTest {

    private static final String PREFACE = "c0de535452300000";
    private static final String PING_ACK_0102 = "00000018000201000000000000000000" + "00000000" + "0102030405060708";

    private static JsonObject parseVector(final String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String pingStart(final String payload) {
        return "{\"kind\":\"ping\",\"payload\":\"" + payload + "\"," + "\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
    }

    private static final String PING_START = pingStart("0102030405060708");

    private static String advance(final long ms) {
        return "{\"kind\":\"advance\",\"ms\":" + ms + ",\"send\":[],\"events\":[]}";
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

        final JsonObject v = limit1000(advance(500), PING_START, advance(500));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(500L);
        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
    }

    @Test
    void ackWaitEndsWhenTheAckIsReceived() {

        final JsonObject v = limit1000(PING_START, advance(999), recv(PING_ACK_0102), advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(999L);
        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
    }

    @Test
    void ackWaitReachingTheLimitExactlyIsDetected() {
        assertThat(AckWaits.reachesLimitExactly(limit1000(PING_START, advance(600), advance(400))))
                .isTrue();
    }

    @Test
    void defaultLimitIsUsedWhenConfigIsOmitted() {
        final JsonObject v = parseVector("{\"setup\":{},\"steps\":[" + PING_START + "," + advance(5000) + "]}");

        assertThat(AckWaits.reachesLimitExactly(v)).isTrue();
    }

    @Test
    void aFrameLengthThatOverflowsAnIntDoesNotCrashOrHang() {

        for (final String hex : new String[] {"c1de5354" + "5230ffff", "7ffffffc" + "00020100"}) {
            final JsonObject v = limit1000(PING_START, recv(hex), advance(1000));

            assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
        }
    }

    @Test
    void aPrefaceWithReservedBytesIsSkippedAndTheFramesAfterItAreRead() {
        final String helloAck = "00000010" + "0001" + "01" + "00" + "0000000000000000" + "0000" + "0000";
        final String helloStart = "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\"}],\"events\":[]}";
        final JsonObject v = limit1000(helloStart, advance(999), recv("c0de53545230ffff" + helloAck), advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(999L);
    }

    @Test
    void anAckSplitAcrossRecvStepsEndsTheWaitOnceItIsComplete() {
        final String head = PING_ACK_0102.substring(0, 10);
        final String tail = PING_ACK_0102.substring(10);
        final JsonObject v = limit1000(PING_START, recv(head), advance(500), recv(tail), advance(500));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(500L);
        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
    }

    @Test
    void bytesInsideAPayloadAreNotReadAsAFrameHeader() {

        final String fakeAck = "0002010000000000";
        final String frame = "00000018" + "0063" + "00" + "00" + "0000000000000000" + "0000" + "0000" + fakeAck;
        final JsonObject v =
                limit1000(PING_START, recv(frame.substring(0, 12)), recv(frame.substring(12)), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
    }

    @Test
    void anAckDeliveredInABinaryMessageEndsTheWait() {
        final JsonObject v =
                websocketLimit1000(PING_START, advance(999), recvMessage("binary", PING_ACK_0102), advance(1));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(999L);
    }

    @Test
    void aTextMessageDoesNotEndTheWait() {
        final JsonObject v = websocketLimit1000(PING_START, recvMessage("text", PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
    }

    @Test
    void aSecondPingDoesNotResetTheFirstPingsWait() {
        final JsonObject v = limit1000(PING_START, advance(600), pingStart("1111111111111111"), advance(400));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(600L, 1000L, 400L);
        assertThat(AckWaits.reachesLimitExactly(v)).isTrue();
    }

    @Test
    void aPingAckEndsOnlyTheWaitWithTheSamePayload() {
        final JsonObject v = limit1000(PING_START, pingStart("1111111111111111"), recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
    }

    @Test
    void aPingAckShorterThanARealPingFrameDoesNotEndTheWait() {

        final String shortAck = "00000014" + "0002" + "01" + "00" + "0000000000000000" + "0000" + "0000" + "01020304";
        final JsonObject v = limit1000(PING_START, recv(shortAck), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
    }

    @Test
    void aDisconnectCancelsTheOpenWaits() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final JsonObject v = limit1000(PING_START, advance(600), disconnect, advance(400));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(600L);
        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
    }

    @Test
    void aCloseStepDoesNotCancelTheOpenWaits() {

        final String close = "{\"kind\":\"close\",\"error_code\":\"NO_ERROR\",\"send\":[],\"events\":[]}";
        final JsonObject v = limit1000(PING_START, advance(600), close, advance(400));

        assertThat(AckWaits.reachesLimitExactly(v)).isTrue();
    }

    @Test
    void aPingWithAnUnknownPayloadIsEndedByAnyPingAck() {
        final String keepalive = "{\"kind\":\"advance\",\"ms\":1,\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject v = limit1000(keepalive, recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1L);
    }

    @Test
    void anAckReceivedInAStepDoesNotEndTheWaitThatTheSameStepStarts() {
        final String ackThenPing =
                "{\"kind\":\"recv\",\"hex\":\"" + PING_ACK_0102 + "\",\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject v = limit1000(ackThenPing, advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(1000L);
    }

    @Test
    void aClosedEventEndsTheOpenWaitsAfterItsStep() {
        final String closing = "{\"kind\":\"advance\",\"ms\":500,\"send\":[],\"events\":[{\"event\":\"closed\"}]}";
        final JsonObject v = limit1000(PING_START, closing, advance(500));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).containsExactly(500L);
        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
    }

    @Test
    void aDisconnectStartsANewByteStream() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final String head = PING_ACK_0102.substring(0, 10);
        final JsonObject v = limit1000(recv(head), disconnect, PING_START, recv(PING_ACK_0102), advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(v)).isEmpty();
    }

    private static final String ZERO_STREAM = "0000000000000000";

    private static final String AUTH_ACK = "00000010" + "0005" + "01" + "00" + ZERO_STREAM + "0000" + "0000";

    private static final String AUTH_FRAME = "00000012" + "0005" + "00" + "00" + ZERO_STREAM + "0000" + "0000" + "0141";

    private static final String CLIENT_AUTH_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"AUTH\",\"mechanism\":\"A\"}],\"events\":[]}";
    private static final String SERVER_HELLO_ACK_START =
            "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}],\"events\":[]}";

    private static JsonObject authLimit(final long ackMs, final long authMs, final String... steps) {
        return parseVector("{\"setup\":{\"config\":{\"ack_timeout_ms\":" + ackMs + ",\"auth_timeout_ms\":" + authMs
                + "}},\"steps\":[" + String.join(",", steps) + "]}");
    }

    @Test
    void aClientAuthStartsAnAckWaitThatAuthAckEnds() {
        final JsonObject open = authLimit(1000, 99999, CLIENT_AUTH_START, advance(999));
        final JsonObject ended = authLimit(1000, 99999, CLIENT_AUTH_START, advance(500), recv(AUTH_ACK), advance(500));

        assertThat(AckWaits.startsAnyWait(open)).isTrue();
        assertThat(AckWaits.elapsedAtEachAdvance(open)).containsExactly(999L);
        assertThat(AckWaits.elapsedAtEachAdvance(ended)).containsExactly(500L);
    }

    @Test
    void aClientAuthWaitUsesTheAckTimeoutLimit() {
        assertThat(AckWaits.reachesLimitExactly(authLimit(1000, 99999, CLIENT_AUTH_START, advance(1000))))
                .isTrue();
        assertThat(AckWaits.reachesLimitExactly(authLimit(99999, 1000, CLIENT_AUTH_START, advance(1000))))
                .isFalse();
    }

    @Test
    void aServerHelloAckStartsAnAuthWaitWithItsOwnLimitThatAnAuthFrameEnds() {
        final JsonObject open = authLimit(99999, 1000, SERVER_HELLO_ACK_START, advance(600), advance(400));
        final JsonObject ended =
                authLimit(99999, 1000, SERVER_HELLO_ACK_START, advance(600), recv(AUTH_FRAME), advance(400));

        assertThat(AckWaits.startsAuthWait(open)).isTrue();
        assertThat(AckWaits.reachesLimitExactly(open)).isTrue();
        assertThat(AckWaits.elapsedAtEachAdvance(ended)).containsExactly(600L);
        assertThat(AckWaits.reachesLimitExactly(authLimit(1000, 99999, SERVER_HELLO_ACK_START, advance(1000))))
                .isFalse();
    }

    @Test
    void theAuthWaitDefaultLimitDiffersFromTheAckWaitDefault() {
        final JsonObject v =
                parseVector("{\"setup\":{},\"steps\":[" + SERVER_HELLO_ACK_START + "," + advance(5000) + "]}");

        assertThat(AckWaits.reachesLimitExactly(v)).isFalse();
        assertThat(AckWaits.reachesLimitExactly(parseVector(
                        "{\"setup\":{},\"steps\":[" + SERVER_HELLO_ACK_START + "," + advance(10000) + "]}")))
                .isTrue();
    }

    @Test
    void twoWaitsCrossingTheirLimitsInOneAdvanceAreDetected() {
        final JsonObject both = authLimit(1000, 1000, helloAckAndHelloStart(), advance(1500));
        final JsonObject apart = authLimit(1000, 3000, helloAckAndHelloStart(), advance(1500));

        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(both)).isEqualTo(2);
        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(apart)).isEqualTo(1);
    }

    @Test
    void twoWaitsWithTheSameCloseReasonCrossingTogetherCountOnce() {
        final JsonObject v = limit1000(PING_START, pingStart("1111111111111111"), advance(1500));

        assertThat(AckWaits.maxLimitsCrossedInOneAdvance(v)).isEqualTo(1);
    }

    private static String helloAckAndHelloStart() {
        return "{\"kind\":\"recv\",\"hex\":\"\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]},"
                + "{\"type\":\"HELLO\"}],\"events\":[]}";
    }

    @Test
    void authAckReceivedThroughMarksTheStepsFromTheOneThatCarriesIt() {
        final JsonObject v = limit1000(recv(PREFACE), recv(AUTH_ACK), advance(1));

        assertThat(AuthGate.ackReceivedThrough(v)).containsExactly(false, true, true);
    }

    @Test
    void anAuthFrameWithoutTheAckFlagIsNotAnAuthAck() {
        final JsonObject v = limit1000(recv(AUTH_FRAME), advance(1));

        assertThat(AuthGate.ackReceivedThrough(v)).containsExactly(false, false);
    }
}
