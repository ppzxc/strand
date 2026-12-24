package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;

final class EndpointEndedConnectionFixture {

    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    static final String PREFACE = "c0de535452300000";

    private EndpointEndedConnectionFixture() {}

    static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    static Endpoint openClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        return client;
    }

    static Endpoint serverAwaitingAuth(final EndpointConfig config) {
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    static Endpoint openServer(final EndpointConfig config) {
        final Endpoint server = serverAwaitingAuth(config);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        return server;
    }

    static Endpoint openServer() {
        return openServer(EndpointConfig.defaults());
    }

    @CanIgnoreReturnValue
    static Endpoint settle(final Endpoint endpoint) {
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        return endpoint;
    }

    static void assertSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }
}
