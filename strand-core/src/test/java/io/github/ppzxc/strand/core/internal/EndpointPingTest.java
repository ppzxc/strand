package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPingTest {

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
    void pingSendsTheEightBytes() {
        final Endpoint server = Handshake.established();

        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        assertThat(Observed.sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void pingWithWrongLengthPayloadIsRejectedLocally() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();

        softly.assertThat(Observed.throwsIllegalArgumentException(() -> client.ping(new byte[3])))
                .isTrue();
        softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        softly.assertAll();
    }
}
