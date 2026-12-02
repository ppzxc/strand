package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointCloseReasonPart0 {

    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    static final String PREFACE = "c0de535452300000";
    static final String BAD_FRAME = "0000000f0004" + "00000000000000000000000000";

    static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static Endpoint openClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    static Event closedEvent(final Endpoint endpoint) {
        final List<Event> events = Drive.drainEvents(endpoint);
        final Event closed = events.get(events.size() - 1);
        assertThat(closed.kind()).isEqualTo(Event.Kind.CLOSED);
        return closed;
    }

    static CloseReason closedReason(final Endpoint endpoint) {
        return closedEvent(endpoint).closeReason().orElseThrow(AssertionError::new);
    }

    static void assertErrorClose(final CloseReason reason, final int errorCode, final CloseReason.Sender sender) {
        assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        assertThat(reason.errorCode()).isEqualTo(errorCode);
        assertThat(reason.sender()).contains(sender);
    }

    static StringBuilder newReason() {
        return new StringBuilder();
    }

    @Test
    void applicationCanAttachUtf8ReasonToClose() {
        final Endpoint server = openServer();

        server.close(ErrorCode.NO_ERROR, "hi");

        assertThat(EndpointTest.hex(Drive.drainMessages(server).get(0).bytes()))
                .isEqualTo("0000001e000300000000000000000000000000000000000000000000000000006869");
    }

    abstract boolean isEndpointCloseReasonPart0();
}
