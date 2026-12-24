package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

abstract class EndpointPart12 extends EndpointPart11 {

    @Test
    void controlFramesWithExtensionsCloseWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("00000014 0002 00 00 0000000000000000 0004 0000 00000000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void extensionsLongerThanTheFrameCloseWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000001000050000000000000000000000050000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void controlFramesWithANonzeroStreamIdCloseWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000001800020000000000000000000100000000" + "0102030405060708"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void pingPayloadMustBeExactlyEightBytesEvenForAnAck() {
        for (final String frame : new String[] {
            "0000001000020000000000000000000000000000",
            "0000001000020100000000000000000000000000",
            "0000001500020100000000000000000001020304050607" + "0809"
        }) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(frame));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void pingResetAndApplicationFramesBeforeThePeerAckCloseWithProtocolError() {
        for (final String frame : new String[] {
            HexFrames.PING,
            "000000140004000000000000000000010000000000000004",
            "0000001001010000000000000000000100000000"
        }) {
            final Endpoint server = Handshake.serverAfterPreface();
            Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
            Drive.drainMessages(server);

            Drive.receive(server, HexFrames.bytes(frame));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void reservedControlTypeZeroIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0000")).isEqualTo(HexFrames.PING_ACK);
    }

    @Test
    void reservedControlTypeSixIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0006")).isEqualTo(HexFrames.PING_ACK);
    }

    @Test
    void reservedControlTypeUnknownIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("00ff")).isEqualTo(HexFrames.PING_ACK);
    }

    @Override
    boolean isEndpointPart11() {
        return true;
    }

    abstract boolean isEndpointPart12();
}
