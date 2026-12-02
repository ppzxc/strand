package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
abstract class EndpointPart1 extends EndpointPart0 {

    static Endpoint serverAfterPreface(final EndpointConfig config) {
        return serverAfterPreface(config, null);
    }

    static Endpoint serverAfterPreface(
            final EndpointConfig config, final EndpointDriver.@Nullable Authentication authentication) {
        final Endpoint server = authentication == null ? Drive.server(config) : Drive.server(config, authentication);
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint serverAfterPreface() {
        return serverAfterPreface(EndpointConfig.defaults().idleIntervalMs(0));
    }

    static Endpoint established() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        assertThat(Drive.drainEvents(server)).isEmpty();
        return server;
    }

    static Endpoint establishedWith(final EndpointConfig config) {
        final Endpoint server = serverAfterPreface(config);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint client() {
        return Endpoint.client(EndpointConfig.defaults().idleIntervalMs(0));
    }

    static void serverPassesAuthGate(final Endpoint server) {
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
    }

    static Endpoint clientBeforeAuth() {
        final Endpoint client = client();
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        return client;
    }

    @Override
    boolean isEndpointPart0() {
        return true;
    }

    abstract boolean isEndpointPart1();
}
