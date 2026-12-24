package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class EndpointClientAuthTest {

    @Test
    void clientSendsTheConfiguredMechanismAndCredentialsInAuth() {
        final Endpoint client =
                Endpoint.client(EndpointConfig.defaults().auth("PLAIN", HexFrames.bytes("0075736572007077")));
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));

        assertThat(Observed.sent(client))
                .isEqualTo(HexFrames.HELLO_ACK + "0000001e00050000" + "0000000000000000" + "00000000" + "05"
                        + "504c41494e" + "0075736572007077");
    }

    @Test
    void clientClosesLocallyWithoutAuthOrCloseWhenItsAuthExceedsThePeerMaxFrameSize() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[20_000]));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(
                client,
                HexFrames.bytes(
                        HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", HexFrames.MIN_FRAME_SIZE))));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.<Object>asList(
                        Observed.sent(client),
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).status(),
                        events.get(0).certainty().orElse(null),
                        events.get(1).kind()))
                .containsExactly(
                        HexFrames.HELLO_ACK,
                        2,
                        Event.Kind.RESULT,
                        Status.UNAVAILABLE,
                        Certainty.NOT_PROCESSED,
                        Event.Kind.CLOSED);
    }

    @Test
    void clientSendsAuthExactlyAtThePeerMaxFrameSize() {
        final int credentials = HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE - 1 - "PLAIN".length();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().auth("PLAIN", new byte[credentials]));
        Drive.drainMessages(client);

        Drive.receive(
                client,
                HexFrames.bytes(
                        HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", HexFrames.MIN_FRAME_SIZE))));

        assertThat(Arrays.asList(
                        Observed.kinds(client), Drive.drainMessages(client).size()))
                .containsExactly(Collections.emptyList(), 2);
    }

    @Test
    void clientReportsTheCredentialLifetimeAndIgnoresUnknownIdentifiers() {
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes("0000001c0005010000000000000000000000000000010000012c00ff00000001"));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.asList(
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).credentialLifetime().orElse(-1L),
                        Drive.drainMessages(client).isEmpty(),
                        Drive.drainEvents(client).isEmpty()))
                .containsExactly(1, Event.Kind.AUTHENTICATED, 300L, true, true);
    }

    @Test
    void authAckWithoutLifetimeReportsNoLifetime() {
        final Endpoint client = Handshake.client();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));

        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        assertThat(Drive.drainEvents(client).get(0).credentialLifetime()).isEmpty();
    }
}
