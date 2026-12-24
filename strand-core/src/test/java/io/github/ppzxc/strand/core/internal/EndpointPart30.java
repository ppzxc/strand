package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart30 extends EndpointPart29 {

    @Test
    void deadlineOfTheLastPendingRequestWhileClosingClosesTheConnection() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0], 100);
        client.close(0);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void lastCancelWhileClosingClosesTheConnection() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.cancel(1);

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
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

    @Test
    void streamNumbersAreExhaustedAfterTheLastNumberAndTheConnectionCloses() {
        final SoftAssertions softly = new SoftAssertions();
        final long[] lastStreamIds = {Long.MAX_VALUE, Long.MAX_VALUE - 1};
        final List<Function<EndpointConfig, Endpoint>> endpointFactories =
                Arrays.asList(Endpoint::client, Handshake::serverAfterPreface);
        final String[] authFrames = {HexFrames.AUTH_ACK, HexFrames.AUTH_ANONYMOUS};
        for (int role = 0; role < lastStreamIds.length; role++) {
            final EndpointConfig config = EndpointConfig.defaults().nextStreamId(lastStreamIds[role]);
            final Endpoint endpoint = endpointFactories.get(role).apply(config);
            Drive.receive(endpoint, HexFrames.bytes(HexFrames.HELLO));
            Drive.receive(endpoint, HexFrames.bytes(HexFrames.HELLO_ACK));
            Drive.receive(endpoint, HexFrames.bytes(authFrames[role]));
            Drive.drainMessages(endpoint);
            Drive.drainEvents(endpoint);
            endpoint.request(257, HexFrames.emptyBody());
            Drive.drainMessages(endpoint);
            Drive.receive(endpoint, HexFrames.bytes(HexFrames.appFrame(lastStreamIds[role], 0, "")));
            Drive.drainEvents(endpoint);

            endpoint.request(257, HexFrames.emptyBody());

            softly.assertThat(Observed.sent(endpoint))
                    .isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM);
            softly.assertThat(Observed.kinds(endpoint)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        }
        softly.assertAll();
    }

    @Test
    void exhaustionWithAPendingRequestWaitsForItAndSendsNoSecondClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        softly.assertThat(isFailedLocally(client)).isTrue();
        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(Long.MAX_VALUE, 0, "")));
        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void exhaustionTakesPrecedenceOverReachingThePeerConcurrentStreamLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, HexFrames.bytes(HexFrames.helloWith("0002" + String.format(Locale.ROOT, "%08x", 1L))));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        softly.assertThat(Observed.sent(client))
                .isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM);
        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart29() {
        return true;
    }

    abstract boolean isEndpointPart30();
}
