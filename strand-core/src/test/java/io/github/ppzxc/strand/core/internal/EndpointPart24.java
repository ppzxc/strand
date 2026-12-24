package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart24 extends EndpointPart23 {

    @Test
    void resetWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final String streamId : new String[] {"0000000000000000", "8000000000000001"}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes("00000010000400" + "00" + streamId + "0000" + "0000" + "00000004"));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void clientDeliversTheResponseStatusAsAResult() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 14, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        softly.assertThat(events.get(0).streamId()).isEqualTo(1);
        softly.assertThat(events.get(0).status()).isEqualTo(14);
        softly.assertAll();
    }

    @Test
    void reservedResponseStatusIsDeliveredAsUnknown() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 200, "")));

        assertThat(Drive.drainEvents(client).get(0).status()).isEqualTo(2);
    }

    @Test
    void responseExtensionsAreOnlyFormatCheckedAndTheirContentIsIgnored() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "00010003000001")));

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT);
    }

    @Test
    void responseWithMalformedExtensionsClosesAndFailsThePendingRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "00090001610009000162")));

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.PROTOCOL_CLOSE);
        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void lastResponseWhileClosingCompletesTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));

        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void responseToAStreamThatIsNotPendingIsIgnored() {
        final Endpoint client = Handshake.establishedClient();

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));

        Observed.assertOpenAndSilent(client);
    }

    @Test
    void requestWithUnknownExtensionTagIsDeliveredEvenWhenItFillsTheLimit() {
        for (final int valueLength : new int[] {3, MAX_EXTENSIONS - 4}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.appFrame(1, 0, unknownTlv(valueLength))));

            assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        }
    }

    @Override
    boolean isEndpointPart23() {
        return true;
    }

    abstract boolean isEndpointPart24();
}
