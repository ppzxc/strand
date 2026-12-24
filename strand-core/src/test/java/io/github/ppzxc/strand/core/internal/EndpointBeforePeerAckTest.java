package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import org.junit.jupiter.api.Test;

class EndpointBeforePeerAckTest {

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

    @Test
    void authBeforeThePeerAckClosesWithProtocolErrorBecauseItIsNotReserved() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00000010" + "0005" + "0000" + "0000000000000000" + "00000000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void closeIsAcceptedBeforeThePeerAck() {
        final Endpoint noError = Handshake.serverAfterPreface();
        Drive.receive(noError, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(noError);
        final Endpoint error = Handshake.serverAfterPreface();
        Drive.receive(error, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(error);

        Drive.receive(noError, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.receive(error, HexFrames.bytes(HexFrames.PROTOCOL_CLOSE));

        assertThat(isClosedSilently(noError) && isClosedSilently(error)).isTrue();
    }

    @Test
    void clientPingBeforeTheServerAckClosesWithProtocolError() {
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.PING));

        Observed.assertClosedWithProtocolError(client);
    }

    @Test
    void closeIsSendableBeforeAckingThePeerHello() {
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);

        client.close(ErrorCode.NO_ERROR);

        assertThat(Observed.sent(client)).isEqualTo(HexFrames.CLOSE_NO_ERROR);
    }

    private static boolean isClosedSilently(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && Observed.kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    private static String sentAfterReservedControlType(final String type) {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00000010" + type + "0000" + "0000000000000000" + "00000000"));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.serverPassesAuthGate(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        return Observed.sent(server);
    }
}
