package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.FAR;
import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.open;
import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.quiet;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointNextDeadlineTest {

    static final byte[] PING_PAYLOAD = {1, 2, 3, 4, 5, 6, 7, 8};

    @Test
    void emptyWhenNothingIsDue() {
        final Endpoint server = open(quiet());

        assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
    }

    @Test
    void reflectsARequestDeadline() {
        final Endpoint server = open(quiet());
        Drive.advance(server, 100);
        server.request(257, new byte[0], 500);

        assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(601));
    }

    @Test
    void advancingToTheRequestDeadlineEndsTheRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(quiet());
        Drive.advance(server, 100);
        server.request(257, new byte[0], 500);
        Drive.drainMessages(server);

        Drive.advance(server, 499);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 2);

        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
        softly.assertAll();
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
