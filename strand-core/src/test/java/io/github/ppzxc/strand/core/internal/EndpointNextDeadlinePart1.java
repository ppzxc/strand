package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointNextDeadlinePart1 extends EndpointNextDeadlinePart0 {

    @Test
    void maximumElapsedNanosDoNotOverflowTheDeadline() {
        final Endpoint server = open(quiet());
        server.advanceTo(Long.MAX_VALUE);
        server.request(257, new byte[0], Long.MAX_VALUE);

        assertThat(server.nextDeadlineNanos()).isEqualTo(OptionalLong.of(Long.MAX_VALUE));
    }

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

    @Override
    boolean isEndpointNextDeadlinePart0() {
        return true;
    }

    abstract boolean isEndpointNextDeadlinePart1();
}
