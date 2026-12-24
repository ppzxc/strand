package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPeerConcurrencyLimitTest {

    @Test
    void requestAtThePeerConcurrentStreamLimitIsNotSent() {
        final Endpoint client = establishedClientWithPeerLimit(1);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(client);
    }

    @Test
    void requestBelowThePeerConcurrentStreamLimitIsSent() {
        final Endpoint client = establishedClientWithPeerLimit(2);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        client.request(257, new byte[0]);

        assertThat(Observed.sent(client)).isEqualTo(HexFrames.requestFrame(257, 3, ""));
    }

    @Test
    void finishedStreamFreesRoomUnderThePeerLimitAndTheFailedRequestKeepsNoNumber() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerLimit(1);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        softly.assertThat(ResultEvents.localUnavailableEvents(Drive.drainEvents(client)))
                .isTrue();
        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));
        Drive.drainEvents(client);

        client.request(257, new byte[0]);

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.requestFrame(257, 3, ""));
        softly.assertAll();
    }

    @Test
    void peerLimitOfZeroSendsNoRequest() {
        final Endpoint client = establishedClientWithPeerLimit(0);

        client.request(257, new byte[0]);

        ResultEvents.assertFailedLocally(client);
    }

    private static Endpoint establishedClientWithPeerLimit(final long peerStreamLimit) {
        final Endpoint client = Handshake.client();
        Drive.receive(
                client,
                HexFrames.bytes(HexFrames.helloWith("0002" + String.format(Locale.ROOT, "%08x", peerStreamLimit))));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        Drive.drainMessages(client);
        return client;
    }
}
