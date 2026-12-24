package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

abstract class EndpointPart14 extends EndpointPart13 {

    @Test
    void serverClosesAfterTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 1001);

        Observed.assertClosedUnresponsive(server);
    }

    @Test
    void theAckCancelsTheWait() {
        final Endpoint server = Handshake.serverAfterPreface(
                EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(Long.MAX_VALUE / 2));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.advance(server, 999);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 10_000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void theWaitStartsWhenTheHelloIsSent() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.advance(server, 5000);
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));
        Drive.drainMessages(server);

        Drive.advance(server, 999);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void noClockEffectOnceClosed() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.advance(server, 5000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void closeDropsTheWait() {
        final Endpoint server = serverAfterCloseDuringWait();

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void closeDuringTheWaitEndsThePingAndRequest() {
        final Endpoint server = serverAfterCloseDuringWait();

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void requestUsesTheOwnNumberSpaceInOrder() {
        final Endpoint server = Handshake.established();

        server.request(257, new byte[] {1, 2});
        server.request(258, new byte[0]);

        assertThat(Observed.sent(server))
                .isEqualTo("0000001201010000000000000000000200000000" + "0102"
                        + "0000001001020000000000000000000400000000");
    }

    @Test
    void clientRequestsStartAtOne() {
        final Endpoint client = Handshake.establishedClient();

        client.request(257, new byte[0]);

        assertThat(Observed.sent(client)).isEqualTo("0000001001010000000000000000000100000000");
    }

    @Override
    boolean isEndpointPart13() {
        return true;
    }

    abstract boolean isEndpointPart14();
}
