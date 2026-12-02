package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointEndedConnectionPart2 extends EndpointEndedConnectionPart1 {

    @Test
    void receivedBytesAreIgnored() {
        forEachEnded(endpoint -> {
            Drive.receive(endpoint, bytes(PREFACE));
            Drive.receive(endpoint, bytes("0000000f0004"));
            Drive.receive(endpoint, bytes("ffffffff"));
            Drive.receive(
                    endpoint, bytes("0000001c00030000000000000000000000000000" + "00000001" + "0000000000000000"));
            assertSilent(endpoint);
        });
    }

    @Test
    void receivedUnitInputsAreIgnored() {
        final Endpoint ended = settle(openUnitInputClient());
        ended.disconnect();
        settle(ended);

        ended.receiveUnsupportedInput(EndpointDriver.ROOMY);
        receiveUnit(ended, new byte[] {1});
        receiveUnit(ended, bytes(PREFACE));

        assertSilent(ended);
    }

    @Test
    void clockAdvanceIsIgnored() {
        forEachEnded(endpoint -> {
            Drive.advance(endpoint, 1_000_000);
            Drive.advance(endpoint, 1_000_000);
            assertSilent(endpoint);
        });
    }

    @Test
    void requestFailsLocallyWithAnUnavailableResultAndUsesATicket() {
        forEachEnded(endpoint -> {
            final long first = endpoint.request(257, new byte[] {1});
            final long second = endpoint.request(257, new byte[0], 100);

            assertThat(second).isEqualTo(first + 1);
            assertThat(Drive.drainMessages(endpoint)).isEmpty();
            final List<Event> events = Drive.drainEvents(endpoint);
            assertThat(events).hasSize(2);
            for (final Event event : events) {
                assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                assertThat(event.streamId()).isZero();
                assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
                assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
            }
            assertThat(endpoint.requestState(first)).isNull();
            assertThat(endpoint.openStreamCount()).isZero();
        });
    }

    @Test
    void requestTooLargeForThePeerStillFailsLocallyOnAnEndedConnection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint ended = settle(openClient());
        ended.disconnect();
        settle(ended);

        ended.request(257, new byte[20_000]);

        softly.assertThat(Drive.drainMessages(ended)).isEmpty();
        softly.assertThat(Drive.drainEvents(ended)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void cancellationsAreIgnored() {
        forEachEnded(endpoint -> {
            endpoint.cancelRequest(0);
            endpoint.cancelRequest(5);
            endpoint.cancel(1);
            endpoint.cancel(99);
            assertSilent(endpoint);
        });
    }

    @Test
    void requestsPendingBeforeTheEndAreNotCancelledAgain() {
        final Endpoint client = openClient();
        final long numbered = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(numbered);
        client.cancel(1);

        assertSilent(client);
    }

    @Test
    void respondingToAPeerRequestIsIgnored() {
        final Endpoint server = openServer();
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        settle(server);
        server.disconnect();
        settle(server);

        server.respond(1, 0, new byte[] {1});
        server.respond(3, 0, new byte[0]);

        assertSilent(server);
    }

    @Override
    boolean isEndpointEndedConnectionPart1() {
        return true;
    }

    abstract boolean isEndpointEndedConnectionPart2();
}
