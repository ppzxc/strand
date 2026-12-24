package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EndpointFirstFrameTest {

    @Test
    void firstFrameThatIsNotHelloClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnApplicationTypeClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("0000001001010000000000000000000100000000"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAReservedControlTypeClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("0000001000050000000000000000000000000000"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithANonzeroStreamIdClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("0000001000010000000000000000000100000000"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithTheAckFlagClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithAnUndefinedFlagClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("0000001000018000000000000000000000000000"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameWithLengthBelowTheMinimumClosesSilently() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("00000004"));

        Observed.assertClosedSilently(server);
    }

    @Test
    void firstFrameStatusAndReservedAreNotChecked() {
        final Endpoint server = Handshake.serverAfterPreface();

        Drive.receive(server, HexFrames.bytes("00000010000100ff00000000000000000000ffff"));

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void firstFrameHelloAboveTheOwnLimitClosesWithProtocolError() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, HexFrames.bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void firstFrameOfTheWrongTypeAboveTheOwnLimitClosesSilently() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, HexFrames.bytes("00003ffd 0002 00 00 0000000000000000 0000 0000"));

        Observed.assertClosedSilently(server);
    }
}
