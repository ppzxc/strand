package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointPart2 extends EndpointPart1 {

    static Endpoint establishedClientWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint client = client();
        Drive.receive(client, bytes(helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    static void clientPassesAuthGate(final Endpoint client) {
        Drive.receive(client, bytes(AUTH_ACK));
        assertThat(kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
    }

    static Endpoint establishedClient() {
        final Endpoint client = clientBeforeAuth();
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        assertThat(kinds(client)).containsExactly(Event.Kind.AUTHENTICATED);
        return client;
    }

    static void assertClosedWithProtocolError(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(PROTOCOL_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static boolean isClosedWithProtocolError(final Endpoint endpoint, final long lastStreamId) {
        final String expectedClose = PROTOCOL_CLOSE.substring(0, PROTOCOL_CLOSE.length() - NO_STREAM.length())
                + String.format(Locale.ROOT, "%016x", lastStreamId);
        return sent(endpoint).equals(expectedClose)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    static void assertClosedUnresponsive(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(NO_ACK_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static void assertClosedSilently(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static boolean isClosedSilently(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    @Override
    boolean isEndpointPart1() {
        return true;
    }

    abstract boolean isEndpointPart2();
}
