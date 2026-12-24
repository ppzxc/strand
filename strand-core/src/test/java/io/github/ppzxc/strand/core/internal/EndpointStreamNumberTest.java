package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointStreamNumberTest {

    @Test
    void requestUsesTheOwnNumberSpaceInOrder() {
        final Endpoint server = Handshake.established();

        server.request(257, new byte[] {1, 2});
        server.request(258, new byte[0]);

        assertThat(Observed.sent(server))
                .isEqualTo("0000001201010000000000000000000200000000" + "0102"
                        + "0000001001020000000000000000000400000000");
    }

    @Test
    void clientRequestsStartAtOne() {
        final Endpoint client = Handshake.establishedClient();

        client.request(257, new byte[0]);

        assertThat(Observed.sent(client)).isEqualTo("0000001001010000000000000000000100000000");
    }

    @Test
    void authAssignsStreamNumberBeforeTheRequestIsWritten() {
        final Endpoint client = Handshake.clientBeforeAuth();
        final long first = client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        assertThat(client.requestState(first)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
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

    @Test
    void nextStreamIdMustBelongToTheRolesNumberSpace() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> Endpoint.client(EndpointConfig.defaults().nextStreamId(2))))
                .isTrue();
        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> Drive.server(EndpointConfig.defaults().nextStreamId(1))))
                .isTrue();
        softly.assertAll();
    }

    private static boolean isFailedLocally(final Endpoint endpoint) {
        return Drive.drainMessages(endpoint).isEmpty()
                && ResultEvents.localUnavailableEvents(Drive.drainEvents(endpoint));
    }
}
