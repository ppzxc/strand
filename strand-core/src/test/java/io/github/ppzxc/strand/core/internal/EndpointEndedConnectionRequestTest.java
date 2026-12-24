package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointEndedConnectionRequestTest {

    @Test
    void requestFailsLocallyWithAnUnavailableResultAndUsesATicket() {
        EndedEndpoints.forEachEnded(endpoint -> {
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
        final Endpoint ended = EndpointEndedConnectionFixture.settle(EndpointEndedConnectionFixture.openClient());
        ended.disconnect();
        EndpointEndedConnectionFixture.settle(ended);

        ended.request(257, new byte[20_000]);

        softly.assertThat(Drive.drainMessages(ended)).isEmpty();
        softly.assertThat(Drive.drainEvents(ended)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void requestsPendingBeforeTheEndAreNotCancelledAgain() {
        final Endpoint client = EndpointEndedConnectionFixture.openClient();
        final long numbered = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(numbered);
        client.cancel(1);

        EndpointEndedConnectionFixture.assertSilent(client);
    }

    @Test
    void respondingToAPeerRequestIsIgnored() {
        final Endpoint server = EndpointEndedConnectionFixture.openServer();
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        EndpointEndedConnectionFixture.settle(server);
        server.disconnect();
        EndpointEndedConnectionFixture.settle(server);

        server.respond(1, 0, new byte[] {1});
        server.respond(3, 0, new byte[0]);

        EndpointEndedConnectionFixture.assertSilent(server);
    }

    @Test
    void endingClearsAWrittenRequestFromTheLedger() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointEndedConnectionFixture.settle(EndpointEndedConnectionFixture.openClient());
        final long written = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(written)).isNotNull();
        client.disconnect();
        EndpointEndedConnectionFixture.settle(client);

        softly.assertThat(client.openStreamCount()).isZero();
        softly.assertThat(client.requestState(written)).isNull();

        client.cancel(1);
        client.cancelRequest(written);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void endingClearsAnUnwrittenRequestFromTheLedger() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointEndedConnectionFixture.settle(EndpointEndedConnectionFixture.openClient());
        final long numbered = client.request(257, new byte[0]);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(numbered)).isNotNull();
        client.disconnect();
        EndpointEndedConnectionFixture.settle(client);

        softly.assertThat(client.openStreamCount()).isZero();
        softly.assertThat(client.requestState(numbered)).isNull();
        client.cancelRequest(numbered);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void endingClearsThePeerPendingStreamsWithoutRefusingThem() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointEndedConnectionFixture.settle(EndpointEndedConnectionFixture.openServer());
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.receive(server, Frames.request(257, 3, new byte[0]));
        Drive.drainEvents(server);
        Drive.receive(server, Frames.request(257, 5, new byte[0]));

        server.respond(1, 0, new byte[] {1});
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        server.disconnect();
        softly.assertThat(Drive.drainMessages(server)).isEmpty();

        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.REQUEST_RECEIVED, Event.Kind.CLOSED);

        server.respond(3, 0, new byte[0]);
        server.respond(5, 0, new byte[0]);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }
}
