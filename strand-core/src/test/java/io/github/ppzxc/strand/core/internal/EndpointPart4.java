package io.github.ppzxc.strand.core.internal;

import java.util.List;

abstract class EndpointPart4 extends EndpointPart3 {

    static Endpoint serverWithDeferredRequest() {
        final Endpoint server = Handshake.serverAfterPreface();
        server.request(257, new byte[0]);
        return server;
    }

    static Endpoint serverAfterHelloAckWithDeferredRequest() {
        final Endpoint server = serverWithDeferredRequest();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        return server;
    }

    static List<Event> deferredRequestEventsAfterClose() {
        final Endpoint server = Handshake.serverAfterPreface(EndpointConfig.defaults());
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        return Drive.drainEvents(server);
    }

    static Endpoint clientWithDeferredRequestsAfterHelloAck() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        return client;
    }

    static Endpoint serverWithDeferredPing() {
        final Endpoint server = Handshake.serverAfterPreface();
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        return server;
    }

    static Endpoint serverAfterHelloAckWithDeferredPing() {
        final Endpoint server = serverWithDeferredPing();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        return server;
    }

    @Override
    boolean isEndpointPart3() {
        return true;
    }

    abstract boolean isEndpointPart4();
}
