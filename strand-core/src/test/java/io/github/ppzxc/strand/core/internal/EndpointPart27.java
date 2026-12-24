package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart27 extends EndpointPart26 {

    @Test
    void lastRespondWhileClosingClosesTheConnection() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        server.respond(1, 0, new byte[0]);

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void respondToAnUnknownStreamDoesNothing() {
        final Endpoint server = Handshake.established();

        server.respond(1, 0, new byte[0]);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void respondCarriesThePayloadInTheResponseFrame() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, HexFrames.bytes("cafe01"));

        assertThat(Observed.sent(server)).isEqualTo("00000013010200000000000000000001" + "0000" + "0000" + "cafe01");
    }

    @Test
    void respondPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint server = establishedServerWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        server.respond(1, 0, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE]);

        assertThat(Observed.concat(Drive.drainMessages(server))).hasSize(HexFrames.MIN_FRAME_SIZE);
    }

    @Test
    void respondPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrFreeingTheStream() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServerWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        softly.assertThat(Observed.throwsIllegalArgumentException(() ->
                        server.respond(1, 0, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(Observed.sent(server)).isEmpty();
        server.respond(1, 0, new byte[0]);
        softly.assertThat(Observed.sent(server)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestPayloadUpToThePeerMaxFrameSizeIsSent() {
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE]);

        assertThat(Observed.concat(Drive.drainMessages(client))).hasSize(HexFrames.MIN_FRAME_SIZE);
    }

    @Test
    void requestPayloadOverThePeerMaxFrameSizeIsRejectedWithoutSendingOrUsingTheNumber() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = establishedClientWithPeerFrameSize(HexFrames.MIN_FRAME_SIZE);

        softly.assertThat(Observed.throwsIllegalArgumentException(
                        () -> client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE + 1])))
                .isTrue();

        softly.assertThat(Observed.sent(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        client.request(257, new byte[0]);
        softly.assertThat(Observed.sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Test
    void requestDeferredBeforeTheAuthGateFailsLocallyWhenItsFrameIsOverThePeerMaxFrameSize() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[HexFrames.MIN_FRAME_SIZE - HexFrames.EMPTY_FRAME_SIZE + 1]);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(
                client,
                HexFrames.bytes(
                        HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", HexFrames.MIN_FRAME_SIZE))));

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.HELLO_ACK + HexFrames.AUTH_ANONYMOUS);
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.AUTHENTICATED);
        softly.assertThat(ResultEvents.localUnavailableEvents(events.subList(1, events.size())))
                .isTrue();
        client.request(257, new byte[0]);
        softly.assertThat(Observed.sent(client)).isEqualTo("00000010010100000000000000000001" + "0000" + "0000");
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart26() {
        return true;
    }

    abstract boolean isEndpointPart27();
}
