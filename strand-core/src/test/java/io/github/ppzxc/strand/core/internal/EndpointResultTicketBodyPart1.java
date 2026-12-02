package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointResultTicketBodyPart1 extends EndpointResultTicketBodyPart0 {

    @Test
    void resultOfAnAnsweredRequestCarriesItsTicket() {
        final Endpoint client = establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);
        final long secondStream = Frames.streamIdOf(sent.get(1).bytes(), 0);

        Drive.receive(client, Frames.response(REQUEST_TYPE, secondStream, OK_STATUS, NO_BYTES));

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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long byTicket = client.request(REQUEST_TYPE, NO_BYTES);
        final long byStream = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);

        client.cancelRequest(byTicket);
        softly.assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(byTicket));
        Drive.drainMessages(client);
        client.cancel(Frames.streamIdOf(sent.get(1).bytes(), 0));
        softly.assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(byStream));
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        softly.assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
        softly.assertThat(events.get(2).kind()).isEqualTo(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void resultOfARequestEndedByCloseAfterLastStreamIdCarriesItsTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        Drive.receive(client, Frames.close(ErrorCode.NO_ERROR, 0));

        final Event result = Drive.drainEvents(client).get(0);
        softly.assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void resultsOfRequestsDeferredBeforeTheAuthGateCarryTheirTicketsWhenTheConnectionBreaks() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client(EndpointConfig.defaults());
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES, 100);

        client.disconnect();

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        softly.assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
        softly.assertAll();
    }

    @Test
    void resultsOfRequestsDeferredBeforeTheAuthGateCarryTheirTicketsWhenCancelledOrExpired() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client(EndpointConfig.defaults());
        final long cancelled = client.request(REQUEST_TYPE, NO_BYTES);
        final long expiring = client.request(REQUEST_TYPE, NO_BYTES, 100);

        client.cancelRequest(cancelled);
        softly.assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(cancelled));
        Drive.advance(client, 101);
        softly.assertThat(onlyResult(client).ticket()).isEqualTo(OptionalLong.of(expiring));
        softly.assertAll();
    }

    @Override
    boolean isEndpointResultTicketBodyPart0() {
        return true;
    }

    abstract boolean isEndpointResultTicketBodyPart1();
}
