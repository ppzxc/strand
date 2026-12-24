package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointRespondTest {

    @Test
    void respondSendsTheResponseWithTheRequestTypeAndFreesTheSlot() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server =
                Handshake.establishedWith(EndpointConfig.defaults().maxConcurrentStreams(1));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, new byte[0]);
        server.respond(1, 0, new byte[0]);

        softly.assertThat(Observed.sent(server)).isEqualTo("00000010010200000000000000000001" + "0000" + "0000");
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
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

    private static Endpoint establishedServerWithPeerFrameSize(final int maxFrameSize) {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(
                server,
                HexFrames.bytes(HexFrames.helloWith("0001" + String.format(Locale.ROOT, "%08x", maxFrameSize))));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.serverPassesAuthGate(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        return server;
    }
}
