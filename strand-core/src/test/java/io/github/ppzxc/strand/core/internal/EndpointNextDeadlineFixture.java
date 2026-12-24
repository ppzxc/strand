package io.github.ppzxc.strand.core.internal;

final class EndpointNextDeadlineFixture {

    static final String PREFACE = "c0de535452300000";
    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    static final long FAR = Long.MAX_VALUE / 4;

    private EndpointNextDeadlineFixture() {}

    static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    static EndpointConfig quiet() {
        return EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(FAR).authTimeoutMs(FAR);
    }

    static Endpoint open(final EndpointConfig config) {
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }
}
