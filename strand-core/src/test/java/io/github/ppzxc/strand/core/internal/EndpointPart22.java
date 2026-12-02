package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart22 extends EndpointPart21 {

    @Test
    void withoutAnIdleIntervalNoIdlePingIsSent() {
        final Endpoint server = established();

        Drive.advance(server, 1_000_000);

        assertOpenAndSilent(server);
    }

    @Test
    void idlePingIsSentWhenNothingWasReceivedForTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000000");
        softly.assertAll();
    }

    @Test
    void aReceivedFrameRestartsTheIdleInterval() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 900);
        Drive.receive(server, bytes(PING));
        softly.assertThat(sent(server)).isEqualTo(PING_ACK);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).hasSize(40 + 16);
        softly.assertAll();
    }

    @Test
    void noNewIdlePingIsSentWhileOneIsWaitingForItsAck() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        softly.assertThat(sent(server)).hasSize(40 + 16);

        Drive.advance(server, 3000);

        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void noIdlePingIsSentWhileAnApplicationPingIsWaitingForItsAck() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 2000);

        assertOpenAndSilent(server);
    }

    @Test
    void anUnansweredIdlePingClosesWithUnresponsiveAfterTheAckWait() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);

        Drive.advance(server, 4999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void anotherIdlePingIsSentAfterTheFirstOneIsAcked() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        Drive.advance(server, 1000);
        Drive.drainMessages(server);
        Drive.receive(server, bytes("0000001800020100000000000000000000000000" + "0000000000000000"));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 1);

        softly.assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0000000000000001");
        softly.assertAll();
    }

    @Test
    void idlePingWaitsForTheAuthGate() {
        final Endpoint server = serverAfterPreface(IDLE_ONE_SECOND);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertOpenAndSilent(server);
    }

    @Override
    boolean isEndpointPart21() {
        return true;
    }

    abstract boolean isEndpointPart22();
}
