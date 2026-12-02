package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart24 extends EndpointPart23 {

    @Test
    void resetWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final String streamId : new String[] {"0000000000000000", "8000000000000001"}) {
            final Endpoint server = established();

            Drive.receive(server, bytes("00000010000400" + "00" + streamId + "0000" + "0000" + "00000004"));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void clientDeliversTheResponseStatusAsAResult() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 14, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(events.get(0).streamId()).isEqualTo(1);
        softly.assertThat(events.get(0).status()).isEqualTo(14);
        softly.assertAll();
    }

    @Test
    void reservedResponseStatusIsDeliveredAsUnknown() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 200, "")));

        assertThat(Drive.drainEvents(client).get(0).status()).isEqualTo(2);
    }

    @Test
    void responseExtensionsAreOnlyFormatCheckedAndTheirContentIsIgnored() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 0, "00010003000001")));

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT);
    }

    @Test
    void responseWithMalformedExtensionsClosesAndFailsThePendingRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(appFrame(1, 0, "00090001610009000162")));

        softly.assertThat(sent(client)).isEqualTo(PROTOCOL_CLOSE);
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void lastResponseWhileClosingCompletesTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, bytes(appFrame(1, 0, "")));

        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void responseToAStreamThatIsNotPendingIsIgnored() {
        final Endpoint client = establishedClient();

        Drive.receive(client, bytes(appFrame(1, 0, "")));

        assertOpenAndSilent(client);
    }

    @Test
    void requestWithUnknownExtensionTagIsDeliveredEvenWhenItFillsTheLimit() {
        for (final int valueLength : new int[] {3, MAX_EXTENSIONS - 4}) {
            final Endpoint server = established();

            Drive.receive(server, bytes(appFrame(1, 0, unknownTlv(valueLength))));

            assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        }
    }

    @Override
    boolean isEndpointPart23() {
        return true;
    }

    abstract boolean isEndpointPart24();
}
