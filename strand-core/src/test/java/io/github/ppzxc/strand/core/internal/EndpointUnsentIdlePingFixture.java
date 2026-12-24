package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

final class EndpointUnsentIdlePingFixture {

    static final EndpointConfig CONFIG =
            EndpointConfig.defaults().idleIntervalMs(500).ackTimeoutMs(1000).authTimeoutMs(Long.MAX_VALUE / 4);
    static final String PREFACE = "c0de535452300000";
    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";

    private EndpointUnsentIdlePingFixture() {}

    static void open(final Endpoint server) {
        Drive.receive(server, EndpointTest.bytes(PREFACE));
        Drive.receive(server, EndpointTest.bytes(HELLO));
        Drive.receive(server, EndpointTest.bytes(HELLO_ACK));
        Drive.receive(server, EndpointTest.bytes(AUTH_ANONYMOUS));
        Drive.drainEvents(server);
        for (EndpointOutput output = server.nextOutput(); output != null; output = server.nextOutput()) {
            server.outputProgress(output.id(), output.bytes().length);
        }
    }

    static Endpoint blockedWithIdlePingQueued() {
        final Endpoint server = Drive.server(CONFIG);
        open(server);
        Drive.advance(server, 500);
        assertThat(server.nextOutput()).isNotNull();
        return server;
    }

    static CloseReason closedReason(final Endpoint endpoint) {
        return Drive.drainEvents(endpoint).stream()
                .filter(e -> e.kind() == Event.Kind.CLOSED)
                .findFirst()
                .orElseThrow(AssertionError::new)
                .closeReason()
                .orElseThrow(AssertionError::new);
    }
}
