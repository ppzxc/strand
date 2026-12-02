package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointResultTicketBodyPart2 extends EndpointResultTicketBodyPart1 {

    @Test
    void resultsOfDeferredRequestsEndedByClosingCarryTheirTickets() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client(EndpointConfig.defaults());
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
        final Endpoint client = client(EndpointConfig.defaults().maxFrameSize(16_384));
        final long ticket = client.request(REQUEST_TYPE, new byte[20_000]);

        Drive.receive(client, Frames.control(FrameType.AUTH, Flags.ACK, NO_BYTES));

        final Event result = resultAfterAuthenticated(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = onlyResult(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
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
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        passAuthGate(client);
        client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = Drive.drainEvents(client).get(0);
        softly.assertThat(result.kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseOfTheStreamLimitCarriesItsTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = client(EndpointConfig.defaults().maxConcurrentStreams(1));
        passAuthGate(client);
        client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = onlyResult(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void eventsOtherThanResultHaveNoTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(REQUEST_TYPE, 1, NO_BYTES));
        server.disconnect();

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(2);
        for (final Event event : events) {
            softly.assertThat(event.ticket()).isEmpty();
        }
        softly.assertAll();
    }

    @Override
    boolean isEndpointResultTicketBodyPart1() {
        return true;
    }

    abstract boolean isEndpointResultTicketBodyPart2();
}
