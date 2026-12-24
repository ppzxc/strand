package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.NO_BYTES;
import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.OK_STATUS;
import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.REQUEST_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointResultTicketTest {

    @Test
    void resultOfAnAnsweredRequestCarriesItsTicket() {
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);
        final long secondStream = Frames.streamIdOf(sent.get(1).bytes(), 0);

        Drive.receive(client, Frames.response(REQUEST_TYPE, secondStream, OK_STATUS, NO_BYTES));

        assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket()).isEqualTo(OptionalLong.of(second));
    }

    @Test
    void resultOfAnExpiredRequestCarriesItsTicket() {
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        client.request(REQUEST_TYPE, NO_BYTES);
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES, 100);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfACancelledRequestCarriesItsTicketWhetherCancelledByTicketOrByStream() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        final long byTicket = client.request(REQUEST_TYPE, NO_BYTES);
        final long byStream = client.request(REQUEST_TYPE, NO_BYTES);
        final List<OutboundMessage> sent = Drive.drainMessages(client);

        client.cancelRequest(byTicket);
        softly.assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket())
                .isEqualTo(OptionalLong.of(byTicket));
        Drive.drainMessages(client);
        client.cancel(Frames.streamIdOf(sent.get(1).bytes(), 0));
        softly.assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket())
                .isEqualTo(OptionalLong.of(byStream));
        softly.assertAll();
    }

    @Test
    void resultOfAResetRequestCarriesItsTicket() {
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);
        final long stream = EndpointResultTicketBodyFixture.sentStreamId(client);

        Drive.receive(client, Frames.reset(stream, ErrorCode.REFUSED));

        assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultsOfRequestsEndedByTheConnectionBreakingCarryTheirTickets() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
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
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        Drive.receive(client, Frames.close(ErrorCode.NO_ERROR, 0));

        final Event result = Drive.drainEvents(client).get(0);
        softly.assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void eventsOtherThanResultHaveNoTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointResultTicketBodyFixture.establishedServer();
        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, NO_BYTES));
        server.disconnect();

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(2);
        for (final Event event : events) {
            softly.assertThat(event.ticket()).isEmpty();
        }
        softly.assertAll();
    }
}
