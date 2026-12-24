package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EndpointHelloAckTest {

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
    void ackHelloWithAPayloadClosesWithProtocolError() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("0000001600010100000000000000000000000000000200000064"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void ackHelloWithANonzeroStreamIdClosesWithProtocolError() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("0000001000010100000000000000000100000000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondParameterHelloClosesWithProtocolError() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondAckClosesWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));

        Observed.assertClosedWithProtocolError(server);
    }
}
