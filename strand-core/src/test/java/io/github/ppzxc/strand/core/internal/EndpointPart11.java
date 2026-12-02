package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart11 extends EndpointPart10 {

    @Test
    void ackHelloWithAPayloadClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("0000001600010100000000000000000000000000000200000064"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void ackHelloWithANonzeroStreamIdClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("0000001000010100000000000000000100000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondParameterHelloClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(HELLO));

        assertClosedWithProtocolError(server);
    }

    @Test
    void aSecondAckClosesWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes(HELLO_ACK));

        assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAboveTheAnnouncedLimitClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00003ffd0002"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAtTheAnnouncedLimitIsAccepted() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00003ffc"));

        assertOpenAndSilent(server);
    }

    @Test
    void frameLengthBelowTheMinimumClosesWithProtocolError() {
        final Endpoint server = established();

        Drive.receive(server, bytes("0000000f0002"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void nothingIsHandledOnceClosed() {
        final Endpoint server = established();
        Drive.receive(server, bytes("0000000f0002"));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(PING));

        assertOpenAndSilent(server);
    }

    @Override
    boolean isEndpointPart10() {
        return true;
    }

    abstract boolean isEndpointPart11();
}
