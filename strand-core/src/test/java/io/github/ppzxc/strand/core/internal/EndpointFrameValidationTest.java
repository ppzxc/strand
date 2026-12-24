package io.github.ppzxc.strand.core.internal;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class EndpointFrameValidationTest {

    @Test
    void nothingIsHandledOnceClosed() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes("0000000f0002"));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        Observed.assertOpenAndSilent(server);
    }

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
    void resetWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final String streamId : new String[] {"0000000000000000", "8000000000000001"}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes("00000010000400" + "00" + streamId + "0000" + "0000" + "00000004"));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void applicationFrameWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final long streamId : new long[] {0, 0x8000000000000001L}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, streamId, "")));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void resetPayloadOtherThanFourBytesClosesWithProtocolError() {
        for (final String payload : new String[] {"", "000000", "0000000000"}) {
            final Endpoint server = Handshake.established();

            Drive.receive(
                    server,
                    HexFrames.bytes(
                            String.format(Locale.ROOT, "%08x00040000%016x00000000", 16 + payload.length() / 2, 1)
                                    + payload));

            Observed.assertClosedWithProtocolError(server);
        }
    }
}
