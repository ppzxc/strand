package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointRequestAfterCloseTest {

    @Test
    void requestAfterCloseIsFailedLocallyWithoutAFrame() {
        final Endpoint server = Handshake.established();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasSentWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterCloseWasReceivedWhileAStreamIsPendingIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void requestAfterTheConnectionClosedIsFailedLocally() {
        final Endpoint server = Handshake.established();
        server.close(ErrorCode.PROTOCOL_ERROR);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(server);
    }

    @Test
    void closeFailsDeferredRequestBeforeItEmitsClosed() {
        assertThat(deferredRequestEventsAfterClose())
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void closeFailsDeferredRequestAsUnavailable() {
        assertThat(deferredRequestEventsAfterClose().get(0).status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Test
    void closeSentEndsDeferredRequestsImmediatelyAsNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(3);
        for (final Event event : events.subList(0, 2)) {
            softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
            softly.assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
            softly.assertThat(event.streamId()).isZero();
            softly.assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
        }
        softly.assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closeReceivedEndsDeferredRequestsImmediatelyAsNotProcessedBeforeTheAuthGate() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).streamId() == 0
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    private static List<Event> deferredRequestEventsAfterClose() {
        final Endpoint server = Handshake.serverAfterPreface(EndpointConfig.defaults());
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        return Drive.drainEvents(server);
    }
}
