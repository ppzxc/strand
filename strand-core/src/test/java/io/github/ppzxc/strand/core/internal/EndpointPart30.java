package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated hex fragments are independent wire-protocol fixtures with exact expected bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class EndpointPart30 extends EndpointPart29 {

    @Test
    void deadlineOfTheLastPendingRequestWhileClosingClosesTheConnection() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0], 100);
        client.close(0);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void lastCancelWhileClosingClosesTheConnection() {
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.cancel(1);

        assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void receivedResetEndsTheRequestWithAStatusFromItsErrorCode() {
        final SoftAssertions softly = new SoftAssertions();
        final int[][] cases = {{4, 1}, {3, 14}, {0, 13}, {1, 13}, {2, 13}, {5, 13}, {6, 13}};
        for (final int[] c : cases) {
            final Endpoint client = establishedClient();
            client.request(257, emptyBody());
            Drive.drainMessages(client);

            Drive.receive(
                    client,
                    bytes(String.format(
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
        final Endpoint server = established();

        Drive.receive(server, bytes("00000014000400000000000000000005" + "0000" + "0000" + "00000004"));
        Drive.receive(server, bytes("00000014000400000000000000000004" + "0000" + "0000" + "00000004"));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void responseWithADifferentTypeEndsTheRequestWithInternalAndSendsNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(requestFrame(258, 1, "")));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).status()).isEqualTo(13);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void streamNumbersAreExhaustedAfterTheLastNumberAndTheConnectionCloses() {
        final SoftAssertions softly = new SoftAssertions();
        final long[][] roles = {{1, Long.MAX_VALUE}, {0, (Long.MAX_VALUE - 1)}};
        for (final long[] role : roles) {
            final EndpointConfig config = EndpointConfig.defaults().nextStreamId(role[1]);
            final Endpoint endpoint = role[0] == 1 ? Endpoint.client(config) : serverAfterPreface(config);
            Drive.receive(endpoint, bytes(HELLO));
            Drive.receive(endpoint, bytes(HELLO_ACK));
            Drive.receive(endpoint, bytes(role[0] == 1 ? AUTH_ACK : AUTH_ANONYMOUS));
            Drive.drainMessages(endpoint);
            Drive.drainEvents(endpoint);
            endpoint.request(257, emptyBody());
            Drive.drainMessages(endpoint);
            Drive.receive(endpoint, bytes(appFrame(role[1], 0, "")));
            Drive.drainEvents(endpoint);

            endpoint.request(257, emptyBody());

            softly.assertThat(sent(endpoint))
                    .isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
            softly.assertThat(kinds(endpoint)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        }
        softly.assertAll();
    }

    @Test
    void exhaustionWithAPendingRequestWaitsForItAndSendsNoSecondClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        softly.assertThat(isFailedLocally(client)).isTrue();
        Drive.receive(client, bytes(appFrame(Long.MAX_VALUE, 0, "")));
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void exhaustionTakesPrecedenceOverReachingThePeerConcurrentStreamLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.receive(client, bytes(helloWith("0002" + String.format(Locale.ROOT, "%08x", 1L))));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        softly.assertThat(sent(client)).isEqualTo("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM);
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart29() {
        return true;
    }

    abstract boolean isEndpointPart30();
}
