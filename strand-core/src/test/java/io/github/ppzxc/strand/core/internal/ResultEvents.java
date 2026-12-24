package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

final class ResultEvents {

    private ResultEvents() {}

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

    static boolean hasSingleResult(
            final Endpoint endpoint, final long streamId, final int status, final Certainty certainty) {
        final List<Event> events = Drive.drainEvents(endpoint);
        return events.size() == 1
                && events.get(0).kind() == Event.Kind.RESULT
                && events.get(0).streamId() == streamId
                && events.get(0).status() == status
                && certainty == events.get(0).certainty().orElse(null);
    }
}
