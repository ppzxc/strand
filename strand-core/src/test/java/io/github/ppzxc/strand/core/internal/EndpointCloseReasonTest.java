package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointCloseReasonTest extends EndpointCloseReasonPart2 {
    @Override
    boolean isEndpointCloseReasonPart2() {
        return true;
    }

    @Test
    void disconnectWhileClosingEndsAsDisconnected() {
        final Endpoint client = openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        client.disconnect();

        assertThat(closedReason(client).kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
    }

    @Test
    void ackTimeoutWhileClosingReportsTheActualErrorCodeSentByMe() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        assertErrorClose(closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void ackTimeoutAfterThePeerClosedReportsTheActualErrorCode() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        assertErrorClose(closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void otherEventsCarryNoCloseReason() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));

        for (final Event event : Drive.drainEvents(client)) {
            assertThat(event.closeReason()).isEmpty();
        }
    }
}
