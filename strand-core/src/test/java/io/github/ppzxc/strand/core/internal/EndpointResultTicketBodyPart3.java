package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointResultTicketBodyPart3 extends EndpointResultTicketBodyPart2 {

    @Test
    void responseBodyIsReadableFromTheAnsweredResult() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE, stream, OK_STATUS, new byte[] {1, 2, 3}));

        assertThat(onlyResult(client).body()).containsExactly(1, 2, 3);
    }

    @Test
    void responseBodyExcludesTheExtensionsArea() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);
        final byte[] unknownExtension = {0x70, 0x00, 0, 4, 0, 0, 0, 9};

        Drive.receive(
                client,
                withExtensions(Frames.response(REQUEST_TYPE, stream, OK_STATUS, new byte[] {5, 6}), unknownExtension));

        assertThat(onlyResult(client).body()).containsExactly(5, 6);
    }

    @Test
    void requestBodyIsReadableFromTheReceivedRequestEvent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();

        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, new byte[] {9, 8, 7}));

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        softly.assertThat(events.get(0).body()).containsExactly(9, 8, 7);
        softly.assertAll();
    }

    @Test
    void changingTheReturnedBodyDoesNotChangeTheEvent() {
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, new byte[] {9, 8, 7}));
        final Event event = Drive.drainEvents(server).get(0);

        event.body()[0] = 0;

        assertThat(event.body()).containsExactly(9, 8, 7);
    }

    @Test
    void reusingTheInputBufferAfterReceiveDoesNotChangeTheBody() {
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(REQUEST_TYPE, 1, new byte[] {9, 8, 7});
        Drive.receive(server, frame);

        Arrays.fill(frame, (byte) 0);

        assertThat(Drive.drainEvents(server).get(0).body()).containsExactly(9, 8, 7);
    }

    @Test
    void responseOfAnotherTypeIsDiscardedWithItsBody() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE + 1, stream, OK_STATUS, new byte[] {1, 2, 3}));

        final Event result = onlyResult(client);
        softly.assertThat(result.status()).isEqualTo(Status.INTERNAL);
        softly.assertThat(result.body()).isEmpty();
        softly.assertAll();
    }

    @Test
    void emptyResponseBodyIsEmpty() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE, stream, OK_STATUS, NO_BYTES));

        assertThat(onlyResult(client).body()).isEmpty();
    }

    @Test
    void resultsWithoutAResponseHaveAnEmptyBody() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long cancelled = client.request(REQUEST_TYPE, new byte[] {1});
        client.request(REQUEST_TYPE, new byte[] {2}, 100);
        client.request(REQUEST_TYPE, new byte[] {3});
        client.cancelRequest(cancelled);
        Drive.advance(client, 101);
        client.disconnect();
        client.request(REQUEST_TYPE, new byte[] {4});

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(5);
        for (final Event event : events) {
            softly.assertThat(event.body()).isEmpty();
        }
        softly.assertAll();
    }

    @Override
    boolean isEndpointResultTicketBodyPart2() {
        return true;
    }

    abstract boolean isEndpointResultTicketBodyPart3();
}
