package io.github.ppzxc.strand.core.internal;

import java.util.Locale;

abstract class EndpointPart5 extends EndpointPart4 {

    static Endpoint serverWithPendingRequestAfterClose() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        return server;
    }

    static Endpoint serverAfterCloseDuringWait() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        Drive.drainEvents(server);

        Drive.advance(server, 2000);
        return server;
    }

    static Endpoint serverAwaitingAuth(final EndpointDriver.Authentication authentication) {
        final Endpoint server = Handshake.serverAfterPreface(EndpointConfig.defaults(), authentication);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint closedByCredentialSignal(final int errorCode) {
        final Endpoint endpoint = Handshake.established();
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        endpoint.close(errorCode);
        return endpoint;
    }

    static String unknownTlv(final int valueLength) {
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < valueLength; i++) {
            value.append("00");
        }
        return String.format(Locale.ROOT, "7777%04x%s", valueLength, value);
    }

    @Override
    boolean isEndpointPart4() {
        return true;
    }

    abstract boolean isEndpointPart5();
}
