package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

abstract class EndpointPart16 extends EndpointPart15 {

    @Test
    void requestWaitsUntilTheAuthGateOpens() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredRequest() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.AUTH_ACK + "0000001001010000000000000000000200000000");
    }

    @Test
    void requestAfterCloseIsFailedLocallyWithoutAFrame() {
        final Endpoint server = Handshake.established();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasSentWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasReceivedWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterTheConnectionClosedIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.close(ErrorCode.PROTOCOL_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void closeFailsDeferredRequestBeforeItEmitsClosed() {
        assertThat(deferredRequestEventsAfterClose())
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void closeFailsDeferredRequestAsUnavailable() {
        assertThat(deferredRequestEventsAfterClose().get(0).status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Override
    boolean isEndpointPart15() {
        return true;
    }

    abstract boolean isEndpointPart16();
}
