package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointIdlePingTest {

    private static final EndpointConfig IDLE_ONE_SECOND =
            EndpointConfig.defaults().ackTimeoutMs(5000).idleIntervalMs(1000);

    @Test
    void withoutAnIdleIntervalNoIdlePingIsSent() {
        final Endpoint server = Handshake.established();

        Drive.advance(server, 1_000_000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void idlePingIsSentWhenNothingWasReceivedForTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);

        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(Observed.sent(server))
                .isEqualTo("0000001800020000000000000000000000000000" + "0000000000000000");
        softly.assertAll();
    }

    @Test
    void aReceivedFrameRestartsTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 900);
        Drive.receive(server, HexFrames.bytes(HexFrames.PING));
        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.PING_ACK);

        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(Observed.sent(server)).hasSize(40 + 16);
        softly.assertAll();
    }

    @Test
    void noNewIdlePingIsSentWhileOneIsWaitingForItsAck() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        softly.assertThat(Observed.sent(server)).hasSize(40 + 16);

        Drive.advance(server, 3000);

        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void noIdlePingIsSentWhileAnApplicationPingIsWaitingForItsAck() {
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 2000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void anUnansweredIdlePingClosesWithUnresponsiveAfterTheAckWait() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);

        Drive.advance(server, 4999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(Observed.isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void anotherIdlePingIsSentAfterTheFirstOneIsAcked() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes("0000001800020100000000000000000000000000" + "0000000000000000"));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(Observed.sent(server))
                .isEqualTo("0000001800020000000000000000000000000000" + "0000000000000001");
        softly.assertAll();
    }

    @Test
    void idlePingWaitsForTheAuthGate() {
        final Endpoint server = Handshake.serverAfterPreface(IDLE_ONE_SECOND);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void idlePingContinuesWhileClosing() {
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertThat(Observed.sent(server)).hasSize(40 + 16);
    }
}
