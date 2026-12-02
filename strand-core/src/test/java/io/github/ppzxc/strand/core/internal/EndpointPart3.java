package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointPart3 extends EndpointPart2 {

    static void assertOpenAndSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    static boolean isOpenAndSilent(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && Drive.drainEvents(endpoint).isEmpty();
    }

    static boolean isClosedUnresponsive(final Endpoint endpoint) {
        return Objects.equals(sent(endpoint), NO_ACK_CLOSE)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    static void assertLocalUnavailableEvents(final List<Event> events) {
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(events.get(0).streamId()).isZero();
    }

    static void assertFailedLocally(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertLocalUnavailableEvents(Drive.drainEvents(endpoint));
    }

    static boolean localUnavailableEvents(final List<Event> events) {
        return events.size() == 1
                && events.get(0).kind() == Event.Kind.RESULT
                && events.get(0).status() == Status.UNAVAILABLE
                && events.get(0).streamId() == 0;
    }

    static boolean isFailedLocally(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty() && localUnavailableEvents(Drive.drainEvents(endpoint));
    }

    static boolean throwsIllegalArgumentException(final Runnable action) {
        boolean caught = false;
        try {
            action.run();
        } catch (final IllegalArgumentException ignored) {
            caught = true;
        }
        return caught;
    }

    static boolean throwsIllegalArgumentExceptionWithMessage(final Runnable action, final String message) {
        boolean matches = false;
        try {
            action.run();
        } catch (final IllegalArgumentException expected) {
            matches = expected.getMessage() != null && expected.getMessage().contains(message);
        }
        return matches;
    }

    static String sentAfterReservedControlType(final String type) {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00000010" + type + "0000" + "0000000000000000" + "00000000"));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.receive(server, bytes(PING));

        return sent(server);
    }

    static Endpoint serverAwaitingAck() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);
        return server;
    }

    @Override
    boolean isEndpointPart2() {
        return true;
    }

    abstract boolean isEndpointPart3();
}
