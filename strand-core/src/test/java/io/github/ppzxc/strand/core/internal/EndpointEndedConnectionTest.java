package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointEndedConnectionTest extends EndpointEndedConnectionPart3 {
    @Override
    boolean isEndpointEndedConnectionPart3() {
        return true;
    }

    @Test
    void endingClearsAWrittenRequestFromTheLedger() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = settle(openClient());
        final long written = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(written)).isNotNull();
        client.disconnect();
        settle(client);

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
        final Endpoint client = settle(openClient());
        final long numbered = client.request(257, new byte[0]);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(numbered)).isNotNull();
        client.disconnect();
        settle(client);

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
        final Endpoint server = settle(openServer());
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
