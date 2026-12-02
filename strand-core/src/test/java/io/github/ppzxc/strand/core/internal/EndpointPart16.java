package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart16 extends EndpointPart15 {

    @Test
    void requestWaitsUntilTheAuthGateOpens() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredRequest() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();
        Drive.drainMessages(server);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(AUTH_ACK + "0000001001010000000000000000000200000000");
    }

    @Test
    void requestAfterCloseIsFailedLocallyWithoutAFrame() {
        final Endpoint server = established();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasSentWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasReceivedWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.receive(server, bytes(CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
    }

    @Test
    void requestAfterTheConnectionClosedIsFailedLocally() {
        final Endpoint server = established();
        server.close(ErrorCode.PROTOCOL_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        assertFailedLocally(server);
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
