package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart12 extends EndpointPart11 {

    @Test
    void controlFramesWithExtensionsCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00000014 0002 00 00 0000000000000000 0004 0000 00000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void extensionsLongerThanTheFrameCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001000050000000000000000000000050000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void controlFramesWithANonzeroStreamIdCloseWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001800020000000000000000000100000000" + "0102030405060708"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void pingPayloadMustBeExactlyEightBytesEvenForAnAck() {
        for (final String frame : new String[] {
            "0000001000020000000000000000000000000000",
            "0000001000020100000000000000000000000000",
            "0000001500020100000000000000000001020304050607" + "0809"
        }) {
            final Endpoint server = established();

            Drive.receive(server, bytes(frame));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void pingResetAndApplicationFramesBeforeThePeerAckCloseWithProtocolError() {
        for (final String frame : new String[] {
            PING, "000000140004000000000000000000010000000000000004", "0000001001010000000000000000000100000000"
        }) {
            final Endpoint server = serverAfterPreface();
            Drive.receive(server, bytes(HELLO));
            Drive.drainMessages(server);

            Drive.receive(server, bytes(frame));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void reservedControlTypeZeroIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0000")).isEqualTo(PING_ACK);
    }

    @Test
    void reservedControlTypeSixIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("0006")).isEqualTo(PING_ACK);
    }

    @Test
    void reservedControlTypeUnknownIsIgnoredBeforeThePeerAck() {
        assertThat(sentAfterReservedControlType("00ff")).isEqualTo(PING_ACK);
    }

    @Override
    boolean isEndpointPart11() {
        return true;
    }

    abstract boolean isEndpointPart12();
}
