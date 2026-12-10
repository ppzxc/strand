package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class AnAckReceivedInAStepDoesNotEndTheWaitThatTheSameStepStartsTest {

    @Test
    void anAckReceivedInAStepDoesNotEndTheWaitThatTheSameStepStarts() {
        final String ackThenPing = "{\"kind\":\"recv\",\"hex\":\"" + AckWaitsTest.PING_ACK_0102
                + "\",\"send\":[{\"type\":\"PING\"}],\"events\":[]}";
        final JsonObject vector = AckWaitsCases.limit1000(ackThenPing, AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).containsExactly(1000L);
    }

    @Test
    void aClosedEventEndsTheOpenWaitsAfterItsStep() {
        final String closing = "{\"kind\":\"advance\",\"ms\":500,\"send\":[],\"events\":[{\"event\":\"closed\"}]}";
        final JsonObject vector = AckWaitsCases.limit1000(AckWaitsTest.PING_START, closing, AckWaitsCases.advance(500));

        Assertions.assertAll(
                "closed event ends the wait after the closing step",
                () -> AckWaitsSamples.assertElapsed(vector, 500L),
                () -> AckWaitsSamples.assertLimitIs(vector, false));
    }

    @Test
    void aDisconnectStartsANewByteStream() {
        final String disconnect = "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}";
        final String head = AckWaitsTest.PING_ACK_0102.substring(0, 10);
        final JsonObject vector = AckWaitsCases.limit1000(
                AckWaitsCases.recv(head),
                disconnect,
                AckWaitsTest.PING_START,
                AckWaitsCases.recv(AckWaitsTest.PING_ACK_0102),
                AckWaitsCases.advance(1000));

        assertThat(AckWaits.elapsedAtEachAdvance(vector)).isEmpty();
    }

    @Test
    void aClientAuthStartsAnAckWaitThatAuthAckEnds() {
        final JsonObject open =
                AckWaitsCases.authLimit(1000, 99_999, AckWaitsTest.CLIENT_AUTH_START, AckWaitsCases.advance(999));
        final JsonObject ended = AckWaitsCases.authLimit(
                1000,
                99_999,
                AckWaitsTest.CLIENT_AUTH_START,
                AckWaitsCases.advance(500),
                AckWaitsCases.recv(AckWaitsTest.AUTH_ACK),
                AckWaitsCases.advance(500));

        Assertions.assertAll(
                "client authentication ACK ends the ACK wait it started",
                () -> AckWaitsSamples.assertStartsAnyWait(open, true),
                () -> AckWaitsSamples.assertElapsed(open, 999L),
                () -> AckWaitsSamples.assertElapsed(ended, 500L));
    }

    @Test
    void aClientAuthWaitUsesTheAckTimeoutLimit() {
        Assertions.assertAll(
                "client authentication uses the ACK timeout",
                () -> AckWaitsSamples.assertLimitIs(
                        AckWaitsCases.authLimit(
                                1000, 99_999, AckWaitsTest.CLIENT_AUTH_START, AckWaitsCases.advance(1000)),
                        true),
                () -> AckWaitsSamples.assertLimitIs(
                        AckWaitsCases.authLimit(
                                99_999, 1000, AckWaitsTest.CLIENT_AUTH_START, AckWaitsCases.advance(1000)),
                        false));
    }

    @Test
    void aServerHelloAckStartsAnAuthWaitWithItsOwnLimitThatAnAuthFrameEnds() {
        final JsonObject open = AckWaitsCases.authLimit(
                99_999, 1000, AckWaitsTest.HELLO_ACK_START, AckWaitsCases.advance(600), AckWaitsCases.advance(400));
        final JsonObject ended = AckWaitsCases.authLimit(
                99_999,
                1000,
                AckWaitsTest.HELLO_ACK_START,
                AckWaitsCases.advance(600),
                AckWaitsCases.recv(AckWaitsTest.AUTH_FRAME),
                AckWaitsCases.advance(400));

        Assertions.assertAll(
                "server hello starts an auth wait with its own timeout",
                () -> AckWaitsSamples.assertStartsAuthWait(open, true),
                () -> AckWaitsSamples.assertLimitIs(open, true),
                () -> AckWaitsSamples.assertElapsed(ended, 600L),
                () -> AckWaitsSamples.assertLimitIs(
                        AckWaitsCases.authLimit(
                                1000, 99_999, AckWaitsTest.HELLO_ACK_START, AckWaitsCases.advance(1000)),
                        false));
    }

    @Test
    void theAuthWaitDefaultLimitDiffersFromTheAckWaitDefault() {
        final JsonObject vector = AckWaitsCases.parseVector(
                "{\"setup\":{},\"steps\":[" + AckWaitsTest.HELLO_ACK_START + "," + AckWaitsCases.advance(5000) + "]}");

        Assertions.assertAll(
                "the default auth wait expires after five seconds, not one",
                () -> AckWaitsSamples.assertLimitIs(vector, false),
                () -> AckWaitsSamples.assertLimitIs(
                        AckWaitsCases.parseVector("{\"setup\":{},\"steps\":[" + AckWaitsTest.HELLO_ACK_START + ","
                                + AckWaitsCases.advance(10_000) + "]}"),
                        true));
    }

    @Test
    void twoWaitsCrossingTheirLimitsInOneAdvanceAreDetected() {
        final JsonObject both = AckWaitsCases.authLimit(
                1000, 1000, AckWaitsSamples.helloAckAndHelloStart(), AckWaitsCases.advance(1500));
        final JsonObject apart = AckWaitsCases.authLimit(
                1000, 3000, AckWaitsSamples.helloAckAndHelloStart(), AckWaitsCases.advance(1500));

        Assertions.assertAll(
                "both waits count separately only when their limits cross together",
                () -> AckWaitsSamples.assertMaxLimitsCrossed(both, 2),
                () -> AckWaitsSamples.assertMaxLimitsCrossed(apart, 1));
    }
}
