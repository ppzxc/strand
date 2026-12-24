package io.github.ppzxc.strand.core.internal;

import org.junit.jupiter.api.Test;

abstract class EndpointPart11 extends EndpointPart10 {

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

    @Test
    void frameLengthAboveTheAnnouncedLimitClosesWithProtocolError() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00003ffd0002"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAtTheAnnouncedLimitIsAccepted() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00003ffc"));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void frameLengthBelowTheMinimumClosesWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f0002"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void nothingIsHandledOnceClosed() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes("0000000f0002"));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.PING));

        Observed.assertOpenAndSilent(server);
    }

    @Override
    boolean isEndpointPart10() {
        return true;
    }

    abstract boolean isEndpointPart11();
}
