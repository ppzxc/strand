package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

final class Observed {

    private Observed() {}

    static byte[] concat(final List<OutboundMessage> messages) {
        final ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (final OutboundMessage message : messages) {
            joined.write(message.bytes(), 0, message.bytes().length);
        }
        return joined.toByteArray();
    }

    static String sent(final Endpoint endpoint) {
        return HexFrames.hex(concat(Drive.drainMessages(endpoint)));
    }

    static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    static void assertClosedWithProtocolError(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(HexFrames.PROTOCOL_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static boolean isClosedWithProtocolError(final Endpoint endpoint, final long lastStreamId) {
        final String expectedClose =
                HexFrames.PROTOCOL_CLOSE.substring(0, HexFrames.PROTOCOL_CLOSE.length() - HexFrames.NO_STREAM.length())
                        + String.format(Locale.ROOT, "%016x", lastStreamId);
        return sent(endpoint).equals(expectedClose)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
    }

    static void assertClosedUnresponsive(final Endpoint endpoint) {
        assertThat(sent(endpoint)).isEqualTo(HexFrames.NO_ACK_CLOSE);
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static void assertClosedSilently(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(kinds(endpoint)).containsExactly(Event.Kind.CLOSED);
    }

    static void assertOpenAndSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    static boolean isOpenAndSilent(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && Drive.drainEvents(endpoint).isEmpty();
    }

    static boolean isClosedUnresponsive(final Endpoint endpoint) {
        return Objects.equals(sent(endpoint), HexFrames.NO_ACK_CLOSE)
                && kinds(endpoint).equals(Collections.singletonList(Event.Kind.CLOSED));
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
}
