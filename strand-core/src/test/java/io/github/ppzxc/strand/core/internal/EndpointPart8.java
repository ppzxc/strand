package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart8 extends EndpointPart7 {

    @Test
    void anHttpRequestInPlaceOfThePrefaceClosesSilently() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("474554202f204854"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void aPartialPrefaceWaitsForTheRest() {
        final Endpoint server = server();

        Drive.receive(server, HexFrames.bytes("c0de5354"));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void helloIsAcknowledgedWithAnEmptyAckHello() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void ackHelloProducesNoOutput() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void pingIsAnsweredWithTheSameEightBytesAndAckFlag() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.PING_ACK);
    }

    @Test
    void anAckPingIsNotAnswered() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void bytesMaySplitAtAnyPosition() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.serverAfterPreface();

        for (final byte b : HexFrames.bytes(HexFrames.HELLO)) {
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
            Drive.receive(server, oneByte(b));
        }

        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
        softly.assertAll();
    }

    @Test
    void drainReturnsEachOutputOnce() {
        final Endpoint server = server();
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));

        assertThat(Arrays.asList(
                        Drive.drainMessages(server).isEmpty(),
                        Drive.drainMessages(server).isEmpty()))
                .containsExactly(false, true);
    }

    @Override
    boolean isEndpointPart7() {
        return true;
    }

    abstract boolean isEndpointPart8();
}
