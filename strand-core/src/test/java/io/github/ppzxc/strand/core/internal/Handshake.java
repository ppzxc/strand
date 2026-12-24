package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;

final class Handshake {

    static final EndpointConfig ONE_SECOND = EndpointConfig.defaults().ackTimeoutMs(1000);

    private Handshake() {}

    static Endpoint serverAfterPreface(final EndpointConfig config) {
        return serverAfterPreface(config, null);
    }

    static Endpoint serverAfterPreface(
            final EndpointConfig config, final EndpointDriver.@Nullable Authentication authentication) {
        final Endpoint server = authentication == null ? Drive.server(config) : Drive.server(config, authentication);
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint serverAfterPreface() {
        return serverAfterPreface(EndpointConfig.defaults().idleIntervalMs(0));
    }

    static Endpoint established() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        assertThat(Drive.drainEvents(server)).isEmpty();
        return server;
    }

    static Endpoint establishedWith(final EndpointConfig config) {
        final Endpoint server = serverAfterPreface(config);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint client() {
        return Endpoint.client(EndpointConfig.defaults().idleIntervalMs(0));
    }

    static void serverPassesAuthGate(final Endpoint server) {
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));
        Drive.drainMessages(server);
    }

    static Endpoint clientBeforeAuth() {
        final Endpoint client = client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        return client;
    }

    static void clientPassesAuthGate(final Endpoint client) {
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
    }

    static Endpoint establishedClient() {
        final Endpoint client = clientBeforeAuth();
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        Drive.drainMessages(client);
        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
        return client;
    }
}
