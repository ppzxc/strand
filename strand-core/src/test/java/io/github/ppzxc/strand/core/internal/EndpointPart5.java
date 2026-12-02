package io.github.ppzxc.strand.core.internal;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointPart5 extends EndpointPart4 {

    static Endpoint serverWithPendingRequestAfterClose() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        return server;
    }

    static Endpoint serverAfterCloseDuringWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, bytes(closeNoErrorLast(2)));
        Drive.drainEvents(server);

        Drive.advance(server, 2000);
        return server;
    }

    static String closeWith(final int errorCode) {
        return closeWithLast(errorCode, 0);
    }

    static Endpoint serverAwaitingAuth(final EndpointDriver.Authentication authentication) {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults(), authentication);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);
        return server;
    }

    static Endpoint closedByCredentialSignal(final int errorCode) {
        final Endpoint endpoint = established();
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        endpoint.close(errorCode);
        return endpoint;
    }

    static String appFrame(final long streamId, final int status, final String extHex) {
        return String.format(
                Locale.ROOT,
                "%08x0101%02x%02x%016x%04x0000%s",
                16 + extHex.length() / 2,
                0,
                status,
                streamId,
                extHex.length() / 2,
                extHex);
    }

    static String unknownTlv(final int valueLength) {
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < valueLength; i++) {
            value.append("00");
        }
        return String.format(Locale.ROOT, "7777%04x%s", valueLength, value);
    }

    static String requestFrame(final int type, final long streamId, final String extHex) {
        return String.format(
                Locale.ROOT,
                "%08x%04x0000%016x%04x0000%s",
                16 + extHex.length() / 2,
                type,
                streamId,
                extHex.length() / 2,
                extHex);
    }

    @Override
    boolean isEndpointPart4() {
        return true;
    }

    abstract boolean isEndpointPart5();
}
