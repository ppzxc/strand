package io.github.ppzxc.strand.core.internal;

final class EndpointResponseHandoffFixture {

    static final int REQUEST_TYPE = 257;
    static final long STREAM = 2;

    private EndpointResponseHandoffFixture() {}

    static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainEvents(server);
        Drive.drainMessages(server);
        return server;
    }

    static byte[] response() {
        return Frames.response(REQUEST_TYPE, STREAM, 0);
    }

    static byte[] reset(final int errorCode) {
        return Frames.reset(STREAM, errorCode);
    }
}
