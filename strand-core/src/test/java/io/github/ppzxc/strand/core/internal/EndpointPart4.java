package io.github.ppzxc.strand.core.internal;

import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointPart4 extends EndpointPart3 {

    static Endpoint serverWithDeferredRequest() {
        final Endpoint server = serverAfterPreface();
        server.request(257, new byte[0]);
        return server;
    }

    static Endpoint serverAfterHelloAckWithDeferredRequest() {
        final Endpoint server = serverWithDeferredRequest();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    static List<Event> deferredRequestEventsAfterClose() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults());
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        return Drive.drainEvents(server);
    }

    static Endpoint clientWithDeferredRequestsAfterHelloAck() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.ping(bytes(PING_PAYLOAD));

        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        return client;
    }

    static Endpoint serverWithDeferredPing() {
        final Endpoint server = serverAfterPreface();
        server.ping(bytes(PING_PAYLOAD));
        return server;
    }

    static Endpoint serverAfterHelloAckWithDeferredPing() {
        final Endpoint server = serverWithDeferredPing();
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    static String closeWithLast(final int errorCode, final long lastStreamId) {
        return "0000001c00030000000000000000000000000000"
                + String.format(Locale.ROOT, "%08x", errorCode)
                + String.format(Locale.ROOT, "%016x", lastStreamId);
    }

    static String closeNoErrorLast(final long lastStreamId) {
        return closeWithLast(ErrorCode.NO_ERROR, lastStreamId);
    }

    @Override
    boolean isEndpointPart3() {
        return true;
    }

    abstract boolean isEndpointPart4();
}
