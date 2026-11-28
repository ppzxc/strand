package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class EndpointResultTicketBodyTest {

    private static final int REQUEST_TYPE = 0x0100;
    private static final int OK = 0;
    private static final byte[] NO_BYTES = new byte[0];

    private static Endpoint client(final EndpointConfig peerConfig) {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, Frames.hello(peerConfig));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        return client;
    }

    private static void passAuthGate(final Endpoint client) {
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
    }

    private static Endpoint establishedClient() {
        final Endpoint client = client(EndpointConfig.defaults());
        passAuthGate(client);
        return client;
    }

    private static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(REQUEST_TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static Event onlyResult(final Endpoint endpoint) {
        final List<Event> events = Drive.drainEvents(endpoint);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        return events.get(0);
    }

    private static long sentStreamId(final Endpoint endpoint) {
        final List<OutboundMessage> messages = Drive.drainMessages(endpoint);
        assertThat(messages).hasSize(1);
        return Frames.streamIdOf(messages.get(0).bytes(), 0);
    }

    private static Event resultAfterAuthenticated(final Endpoint client) {
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.RESULT);
        return events.get(1);
    }

    @Test
    void resultOfAnAnsweredRequestCarriesItsTicket() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);
        final long secondStream = Frames.streamIdOf(sent.get(1).bytes(), 0);

        Drive.receive(client, Frames.response(REQUEST_TYPE, secondStream, OK, NO_BYTES));

        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(second));
    }

    @Test
    void resultOfAnExpiredRequestCarriesItsTicket() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES, 100);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfACancelledRequestCarriesItsTicketWhetherCancelledByTicketOrByStream() {
        final Endpoint client = establishedClient();
        final long byTicket = client.request(REQUEST_TYPE, NO_BYTES);
        final long byStream = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);

        client.cancelRequest(byTicket);
        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(byTicket));
        Drive.drainMessages(client);
        client.cancel(Frames.streamIdOf(sent.get(1).bytes(), 0));
        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(byStream));
    }

    @Test
    void resultOfAResetRequestCarriesItsTicket() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.reset(stream, ErrorCode.REFUSED));

        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultsOfRequestsEndedByTheConnectionBreakingCarryTheirTickets() {
        final Endpoint client = establishedClient();
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
        assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
    }

    @Test
    void resultOfARequestEndedByCloseAfterLastStreamIdCarriesItsTicket() {
        final Endpoint client = establishedClient();
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        Drive.receive(client, Frames.close(ErrorCode.NO_ERROR, 0));

        final Event result = Drive.drainEvents(client).get(0);
        assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultsOfRequestsDeferredBeforeTheAuthGateCarryTheirTicketsWhenTheConnectionBreaks() {
        final Endpoint client = client(EndpointConfig.defaults());
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES, 100);

        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
    }

    @Test
    void resultsOfRequestsDeferredBeforeTheAuthGateCarryTheirTicketsWhenCancelledOrExpired() {
        final Endpoint client = client(EndpointConfig.defaults());
        final long cancelled = client.request(REQUEST_TYPE, NO_BYTES);
        final long expiring = client.request(REQUEST_TYPE, NO_BYTES, 100);

        client.cancelRequest(cancelled);
        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(cancelled));
        Drive.advance(client, 101);
        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(expiring));
    }

    @Test
    void resultsOfDeferredRequestsEndedByClosingCarryTheirTickets() {
        final Endpoint client = client(EndpointConfig.defaults());
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
    }

    @Test
    void resultOfADeferredRequestThatIsTooLargeWhenSentCarriesItsTicket() {
        final Endpoint client = client(EndpointConfig.defaults().maxFrameSize(16384));
        final long ticket = client.request(REQUEST_TYPE, new byte[20000]);

        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        final Event result = resultAfterAuthenticated(client);
        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfADeferredRequestOverTheStreamLimitWhenSentCarriesItsTicket() {
        final Endpoint client = client(EndpointConfig.defaults().maxConcurrentStreams(1));
        client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        assertThat(resultAfterAuthenticated(client).ticket()).isEqualTo(OptionalLong.of(second));
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseTheConnectionIsClosingCarriesItsTicket() {
        final Endpoint client = establishedClient();
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = onlyResult(client);
        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseTheConnectionEndedCarriesItsTicket() {
        final Endpoint client = establishedClient();
        client.disconnect();
        Drive.drainEvents(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseStreamNumbersAreExhaustedCarriesItsTicket() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        passAuthGate(client);
        client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = Drive.drainEvents(client).get(0);
        assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseOfTheStreamLimitCarriesItsTicket() {
        final Endpoint client = client(EndpointConfig.defaults().maxConcurrentStreams(1));
        passAuthGate(client);
        client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = onlyResult(client);
        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void eventsOtherThanResultHaveNoTicket() {
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, NO_BYTES));
        server.disconnect();

        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(2);
        for (final Event event : events) {
            assertThat(event.ticket()).isEmpty();
        }
    }

    @Test
    void responseBodyIsReadableFromTheAnsweredResult() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE, stream, OK, new byte[] {1, 2, 3}));

        assertThat(onlyResult(client).body()).containsExactly(1, 2, 3);
    }

    @Test
    void responseBodyExcludesTheExtensionsArea() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);
        final byte[] unknownExtension = {0x70, 0x00, 0, 4, 0, 0, 0, 9};

        Drive.receive(
                client, withExtensions(Frames.response(REQUEST_TYPE, stream, OK, new byte[] {5, 6}), unknownExtension));

        assertThat(onlyResult(client).body()).containsExactly(5, 6);
    }

    private static byte[] withExtensions(final byte[] frame, final byte[] extensions) {
        final byte[] out = new byte[frame.length + extensions.length];
        System.arraycopy(frame, 0, out, 0, Frames.HEADER_SIZE);
        System.arraycopy(extensions, 0, out, Frames.HEADER_SIZE, extensions.length);
        System.arraycopy(
                frame,
                Frames.HEADER_SIZE,
                out,
                Frames.HEADER_SIZE + extensions.length,
                frame.length - Frames.HEADER_SIZE);
        final int length = frame.length - 4 + extensions.length;
        out[0] = (byte) (length >>> 24);
        out[1] = (byte) (length >>> 16);
        out[2] = (byte) (length >>> 8);
        out[3] = (byte) length;
        out[16] = (byte) (extensions.length >>> 8);
        out[17] = (byte) extensions.length;
        return out;
    }

    @Test
    void requestBodyIsReadableFromTheReceivedRequestEvent() {
        final Endpoint server = establishedServer();

        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, new byte[] {9, 8, 7}));

        final List<Event> events = Drive.drainEvents(server);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        assertThat(events.get(0).body()).containsExactly(9, 8, 7);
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
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE + 1, stream, OK, new byte[] {1, 2, 3}));

        final Event result = onlyResult(client);
        assertThat(result.status()).isEqualTo(Status.INTERNAL);
        assertThat(result.body()).isEmpty();
    }

    @Test
    void emptyResponseBodyIsEmpty() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = sentStreamId(client);

        Drive.receive(client, Frames.response(REQUEST_TYPE, stream, OK, NO_BYTES));

        assertThat(onlyResult(client).body()).isEmpty();
    }

    @Test
    void resultsWithoutAResponseHaveAnEmptyBody() {
        final Endpoint client = establishedClient();
        final long cancelled = client.request(REQUEST_TYPE, new byte[] {1});
        client.request(REQUEST_TYPE, new byte[] {2}, 100);
        client.request(REQUEST_TYPE, new byte[] {3});
        client.cancelRequest(cancelled);
        Drive.advance(client, 101);
        client.disconnect();
        client.request(REQUEST_TYPE, new byte[] {4});

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(5);
        for (final Event event : events) {
            assertThat(event.body()).isEmpty();
        }
    }

    @Test
    void closedAndAuthenticatedEventsHaveAnEmptyBody() {
        final Endpoint client = client(EndpointConfig.defaults());
        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));
        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        for (final Event event : events) {
            assertThat(event.body()).isEmpty();
        }
    }
}
