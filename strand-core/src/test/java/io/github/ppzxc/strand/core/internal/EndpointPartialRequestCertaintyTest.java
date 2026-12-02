package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointPartialRequestCertaintyTest {
    @Test
    void errorCloseAfterPartialProgressIsUnknownAndPeerReceivesTheRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        connect(client, server);

        client.request(257, new byte[] {1, 2, 3});
        final EndpointOutput request = Drive.nextOutput(client);
        final int firstPart = 5;
        deliver(client, server, request, 0, firstPart);

        client.close(ErrorCode.INTERNAL_ERROR);

        final List<Event> clientEvents = Drive.drainEvents(client);
        softly.assertThat(clientEvents).extracting(Event::kind).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertThat(clientEvents.get(0).certainty()).hasValue(Certainty.UNKNOWN);

        deliver(client, server, request, firstPart, request.length() - firstPart);
        pump(client, server);

        softly.assertThat(Drive.drainEvents(server)).extracting(Event::kind).contains(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void disconnectAfterPartialProgressStaysNotProcessed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        connect(client, server);

        client.request(257, new byte[] {1, 2, 3});
        final EndpointOutput request = Drive.nextOutput(client);
        deliver(client, server, request, 0, 5);

        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).extracting(Event::kind).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void disconnectAfterGracefulCloseStartedStaysNotProcessedForPartialRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        connect(client, server);

        client.request(257, new byte[] {1, 2, 3});
        final EndpointOutput request = Drive.nextOutput(client);
        deliver(client, server, request, 0, 5);

        client.close(ErrorCode.NO_ERROR);
        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).extracting(Event::kind).contains(Event.Kind.RESULT);
        softly.assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);
        softly.assertAll();
    }

    @Test
    void errorCloseWithoutAnyWrittenByteIsNotProcessedAndFrameIsNotSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        connect(client, server);

        client.request(257, new byte[] {1, 2, 3});
        client.close(ErrorCode.INTERNAL_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).extracting(Event::kind).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertThat(events.get(0).certainty()).hasValue(Certainty.NOT_PROCESSED);
        pump(client, server);
        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .doesNotContain(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void errorCloseAfterFullHandoffIsUnknownExactlyOnce() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        connect(client, server);

        client.request(257, new byte[] {1, 2, 3});
        final EndpointOutput request = Drive.nextOutput(client);
        deliver(client, server, request, 0, request.length());

        client.close(ErrorCode.INTERNAL_ERROR);
        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).extracting(Event::kind).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertThat(events.get(0).certainty()).hasValue(Certainty.UNKNOWN);
        softly.assertAll();
    }

    private static void connect(final Endpoint client, final Endpoint server) {
        pump(client, server);
        Drive.drainEvents(client);
        Drive.drainEvents(server);
    }

    private static void pump(final Endpoint client, final Endpoint server) {
        boolean moved = true;
        while (moved) {
            final boolean forward = move(client, server);
            final boolean backward = move(server, client);
            moved = forward || backward;
        }
    }

    private static boolean move(final Endpoint from, final Endpoint destination) {
        boolean moved = false;
        for (EndpointOutput output = from.nextOutput(); output != null; output = from.nextOutput()) {
            deliver(from, destination, output, 0, output.length());
            moved = true;
        }
        return moved;
    }

    private static void deliver(
            final Endpoint from,
            final Endpoint destination,
            final EndpointOutput output,
            final int offset,
            final int count) {
        from.outputProgress(output.id(), count);
        Drive.receive(destination, Arrays.copyOfRange(output.bytes(), offset, offset + count));
    }
}
