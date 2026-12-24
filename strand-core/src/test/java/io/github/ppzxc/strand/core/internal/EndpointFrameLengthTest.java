package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointFrameLengthTest {

    @Test
    void frameLengthAboveTheAnnouncedLimitClosesWithProtocolError() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00003ffd0002"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void frameLengthAtTheAnnouncedLimitIsAccepted() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00003ffc"));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void frameLengthBelowTheMinimumClosesWithProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f0002"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void closeFrameWithLengthBelowMinimumClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f0003" + "00000000000000000000000000"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closeFrameWithLengthAboveMaxFrameSizeClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("00400001" + "0003000000000000" + "00000000"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void nonCloseFrameWithLengthBelowMinimumStillGetsProtocolError() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f0004" + "00000000000000000000000000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void closeFrameWithBadLengthIsSilentEvenWhenTheTypeArrivesLater() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000000f"));
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.receive(server, HexFrames.bytes("0003"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }
}
