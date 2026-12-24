package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCloseReasonDisconnectTest {

    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    static final String PREFACE = "c0de535452300000";

    @Test
    void disconnectWithoutCloseEndsAsDisconnected() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        server.disconnect();

        final CloseReason reason = EndpointCloseReasonFixture.closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
        softly.assertThat(reason.sender()).isEmpty();
        softly.assertAll();
    }

    @Test
    void disconnectBeforeTheAuthGateEndsAsDisconnected() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, EndpointCloseReasonFixture.bytes(HELLO));
        Drive.receive(client, EndpointCloseReasonFixture.bytes(HELLO_ACK));

        client.disconnect();

        assertThat(EndpointCloseReasonFixture.closedReason(client).kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
    }

    @Test
    void disconnectWhileClosingEndsAsDisconnected() {
        final Endpoint client = EndpointCloseReasonFixture.openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        client.disconnect();

        assertThat(EndpointCloseReasonFixture.closedReason(client).kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
    }

    @Test
    void ackTimeoutWhileClosingReportsTheActualErrorCodeSentByMe() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, EndpointCloseReasonFixture.bytes(PREFACE));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO_ACK));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void ackTimeoutAfterThePeerClosedReportsTheActualErrorCode() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, EndpointCloseReasonFixture.bytes(PREFACE));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO_ACK));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void otherEventsCarryNoCloseReason() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, EndpointCloseReasonFixture.bytes(HELLO));
        Drive.receive(client, EndpointCloseReasonFixture.bytes(HELLO_ACK));
        Drive.receive(client, EndpointCloseReasonFixture.bytes(AUTH_ACK));

        for (final Event event : Drive.drainEvents(client)) {
            assertThat(event.closeReason()).isEmpty();
        }
    }
}
