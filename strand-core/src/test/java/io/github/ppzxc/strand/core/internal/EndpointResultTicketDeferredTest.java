package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.NO_BYTES;
import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.REQUEST_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointResultTicketDeferredTest {

    static Event resultAfterAuthenticated(final Endpoint client) {
        final List<Event> events = Drive.drainEvents(client);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        assertThat(events.get(1).kind()).isEqualTo(Event.Kind.RESULT);
        return events.get(1);
    }

    @Test
    void resultsOfRequestsDeferredBeforeTheAuthGateCarryTheirTicketsWhenTheConnectionBreaks() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointResultTicketBodyFixture.client(EndpointConfig.defaults());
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
        final Endpoint client = EndpointResultTicketBodyFixture.client(EndpointConfig.defaults());
        final long cancelled = client.request(REQUEST_TYPE, NO_BYTES);
        final long expiring = client.request(REQUEST_TYPE, NO_BYTES, 100);

        client.cancelRequest(cancelled);
        softly.assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket())
                .isEqualTo(OptionalLong.of(cancelled));
        Drive.advance(client, 101);
        softly.assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket())
                .isEqualTo(OptionalLong.of(expiring));
        softly.assertAll();
    }

    @Test
    void resultsOfDeferredRequestsEndedByClosingCarryTheirTickets() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointResultTicketBodyFixture.client(EndpointConfig.defaults());
        final long first = client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        client.close(ErrorCode.NO_ERROR);

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).ticket()).isEqualTo(OptionalLong.of(first));
        softly.assertThat(events.get(1).ticket()).isEqualTo(OptionalLong.of(second));
        softly.assertAll();
    }

    @Test
    void resultOfADeferredRequestThatIsTooLargeWhenSentCarriesItsTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client =
                EndpointResultTicketBodyFixture.client(EndpointConfig.defaults().maxFrameSize(16_384));
        final long ticket = client.request(REQUEST_TYPE, new byte[20_000]);

        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        final Event result = resultAfterAuthenticated(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void resultOfADeferredRequestOverTheStreamLimitWhenSentCarriesItsTicket() {
        final Endpoint client =
                EndpointResultTicketBodyFixture.client(EndpointConfig.defaults().maxConcurrentStreams(1));
        client.request(REQUEST_TYPE, NO_BYTES);
        final long second = client.request(REQUEST_TYPE, NO_BYTES);

        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        assertThat(resultAfterAuthenticated(client).ticket()).isEqualTo(OptionalLong.of(second));
    }
}
