package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.NO_BYTES;
import static io.github.ppzxc.strand.core.internal.EndpointResultTicketBodyFixture.REQUEST_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointResultTicketRefusedTest {

    @Test
    void resultOfARequestRefusedLocallyBecauseTheConnectionIsClosingCarriesItsTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = EndpointResultTicketBodyFixture.onlyResult(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseTheConnectionEndedCarriesItsTicket() {
        final Endpoint client = EndpointResultTicketBodyFixture.establishedClient();
        client.disconnect();
        Drive.drainEvents(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        assertThat(EndpointResultTicketBodyFixture.onlyResult(client).ticket()).isEqualTo(OptionalLong.of(ticket));
    }

    @Test
    void resultOfARequestRefusedLocallyBecauseStreamNumbersAreExhaustedCarriesItsTicket() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(client, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        EndpointResultTicketBodyFixture.passAuthGate(client);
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
        final Endpoint client =
                EndpointResultTicketBodyFixture.client(EndpointConfig.defaults().maxConcurrentStreams(1));
        EndpointResultTicketBodyFixture.passAuthGate(client);
        client.request(REQUEST_TYPE, NO_BYTES);
        Drive.drainMessages(client);

        final long ticket = client.request(REQUEST_TYPE, NO_BYTES);

        final Event result = EndpointResultTicketBodyFixture.onlyResult(client);
        softly.assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(result.ticket()).isEqualTo(OptionalLong.of(ticket));
        softly.assertAll();
    }
}
