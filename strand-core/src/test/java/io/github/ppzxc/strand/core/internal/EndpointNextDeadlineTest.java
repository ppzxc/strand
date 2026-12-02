package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointNextDeadlineTest extends EndpointNextDeadlinePart1 {
    @Override
    boolean isEndpointNextDeadlinePart1() {
        return true;
    }

    @Test
    void reflectsTheIdlePingSchedule() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet().idleIntervalMs(3000));
        Drive.advance(server, 100);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(3000));
        Drive.advance(server, 2899);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        Drive.advance(server, 1);
        softly.assertThat(Drive.drainMessages(server)).isNotEmpty();
        softly.assertAll();
    }

    @Test
    void anIdlePingWaitsForItsAckBeforeTheNextIdlePing() {
        final Endpoint server = open(quiet().idleIntervalMs(3000));
        Drive.advance(server, 3000);
        Drive.drainMessages(server);

        assertThat(server.nextDeadline().getAsLong()).isGreaterThan(3000 + 3000);
    }

    @Test
    void returnsTheEarliestOfSeveral() {
        final Endpoint server = open(EndpointConfig.defaults()
                .idleIntervalMs(0)
                .ackTimeoutMs(1000)
                .authTimeoutMs(FAR)
                .idleIntervalMs(5000));
        server.request(257, new byte[0], 4000);
        Drive.advance(server, 200);
        server.ping(PING_PAYLOAD);
        Drive.drainMessages(server);

        assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1201));
    }

    @Test
    void emptyOnceTheConnectionEnded() {
        final Endpoint server = open(quiet().idleIntervalMs(3000));
        server.request(257, new byte[0], 500);
        server.ping(PING_PAYLOAD);

        server.disconnect();

        assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
    }
}
