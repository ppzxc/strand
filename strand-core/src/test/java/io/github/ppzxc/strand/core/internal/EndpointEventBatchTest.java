package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointEventBatchTest {

    private static final int REQUEST_TYPE = 0x0100;
    private static final byte[] NO_BYTES = new byte[0];

    @Test
    void boundedDrainsPreserveOrderWithoutLosingEventsAcrossBatches() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(REQUEST_TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        for (long streamId = 1; streamId <= 33; streamId += 2) {
            Drive.receive(server, Frames.request(REQUEST_TYPE, streamId, NO_BYTES));
        }

        softly.assertThat(server.drainEvents(0)).isEmpty();
        final List<Long> drainedStreamIds = new ArrayList<>();
        while (true) {
            final List<Event> batch = server.drainEvents(4);
            if (batch.isEmpty()) {
                break;
            }
            batch.stream().map(Event::streamId).forEach(drainedStreamIds::add);
        }

        softly.assertThat(drainedStreamIds)
                .containsExactly(1L, 3L, 5L, 7L, 9L, 11L, 13L, 15L, 17L, 19L, 21L, 23L, 25L, 27L, 29L, 31L, 33L);
        softly.assertAll();
    }
}
