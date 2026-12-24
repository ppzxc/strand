package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointResponseTest {

    @Test
    void resetWithCloseOnlyOrReservedCodesIsTreatedAsAnyOtherReset() {
        final SoftAssertions softly = new SoftAssertions();
        for (final String code : new String[] {"00000005", "00000006", "00000007", "00000008", "ffffffff"}) {
            final Endpoint client = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
            Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
            Handshake.clientPassesAuthGate(client);
            client.request(257, HexFrames.emptyBody());
            Drive.drainMessages(client);

            Drive.receive(client, HexFrames.bytes("00000014000400000000000000000001" + "0000" + "0000" + code));

            softly.assertThat(Drive.drainEvents(client)).singleElement().satisfies(event -> {
                softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                softly.assertThat(event.status()).isEqualTo(Status.INTERNAL);
            });
            softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        }
        softly.assertAll();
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
    void responseToAStreamThatIsNotPendingIsIgnored() {
        final Endpoint client = Handshake.establishedClient();

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));

        Observed.assertOpenAndSilent(client);
    }

    @Test
    void receivedResetEndsTheRequestWithAStatusFromItsErrorCode() {
        final SoftAssertions softly = new SoftAssertions();
        final int[][] cases = {{4, 1}, {3, 14}, {0, 13}, {1, 13}, {2, 13}, {5, 13}, {6, 13}};
        for (final int[] c : cases) {
            final Endpoint client = Handshake.establishedClient();
            client.request(257, HexFrames.emptyBody());
            Drive.drainMessages(client);

            Drive.receive(
                    client,
                    HexFrames.bytes(String.format(
                            Locale.ROOT, "00000014000400000000000000000001" + "00000000" + "0000%04x", c[0])));

            final List<Event> events = Drive.drainEvents(client);
            softly.assertThat(events).hasSize(1);
            softly.assertThat(events.get(0).status()).as("error_code %d", c[0]).isEqualTo(c[1]);
            softly.assertThat(Drive.drainMessages(client)).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void resetOnAStreamThatIsNotPendingIsDropped() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("00000014000400000000000000000005" + "0000" + "0000" + "00000004"));
        Drive.receive(server, HexFrames.bytes("00000014000400000000000000000004" + "0000" + "0000" + "00000004"));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void responseWithADifferentTypeEndsTheRequestWithInternalAndSendsNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.requestFrame(258, 1, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(13);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }
}
