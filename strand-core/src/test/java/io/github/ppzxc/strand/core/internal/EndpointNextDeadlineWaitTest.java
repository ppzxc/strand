package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.bytes;
import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.open;
import static io.github.ppzxc.strand.core.internal.EndpointNextDeadlineFixture.quiet;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointNextDeadlineWaitTest {

    static final String PREFACE = "c0de535452300000";
    static final String HELLO = "0000001000010000000000000000000000000000";
    static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    static final byte[] PING_PAYLOAD = {1, 2, 3, 4, 5, 6, 7, 8};
    static final long FAR = Long.MAX_VALUE / 4;
    static final String PING_ACK = "0000001800020100000000000000000000000000" + "0102030405060708";

    @Test
    void reflectsTheAckWaitOfTheHelloAndEndingItClosesTheConnection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(
                EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(1000).authTimeoutMs(FAR));
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1001));
        Drive.advance(server, 1000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);
        softly.assertThat(Drive.drainEvents(server)).isNotEmpty();
        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
        softly.assertAll();
    }

    @Test
    void reflectsTheAckWaitOfThePing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = open(
                EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(1000).authTimeoutMs(FAR));
        Drive.advance(server, 300);
        server.ping(PING_PAYLOAD);
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1301));
        Drive.receive(server, bytes(PING_ACK));
        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
        softly.assertAll();
    }

    @Test
    void reflectsTheAckWaitOfTheAuth() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client =
                Endpoint.client(EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(1000));
        Drive.drainMessages(client);
        Drive.advance(client, 200);
        Drive.receive(client, bytes(HELLO));
        Drive.drainMessages(client);

        softly.assertThat(client.nextDeadline()).isEqualTo(OptionalLong.of(1001));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.drainMessages(client);

        softly.assertThat(client.nextDeadline()).isEqualTo(OptionalLong.of(1201));
        softly.assertAll();
    }

    @Test
    void reflectsTheServerAuthWait() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(
                EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(FAR).authTimeoutMs(700));
        Drive.receive(server, bytes(PREFACE));
        Drive.advance(server, 50);
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(751));
        Drive.advance(server, 700);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);
        softly.assertThat(Drive.drainEvents(server)).isNotEmpty();
        softly.assertAll();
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
}
