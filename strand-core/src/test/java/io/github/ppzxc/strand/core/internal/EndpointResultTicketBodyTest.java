package io.github.ppzxc.strand.core.internal;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointResultTicketBodyTest extends EndpointResultTicketBodyPart3 {
    @Override
    boolean isEndpointResultTicketBodyPart3() {
        return true;
    }

    @Test
    void closedAndAuthenticatedEventsHaveAnEmptyBody() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client(EndpointConfig.defaults());
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(2);
        for (final Event event : events) {
            softly.assertThat(event.body()).isEmpty();
        }
        softly.assertAll();
    }
}
