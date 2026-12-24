package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart31 extends EndpointPart30 {

    @Test
    void largestStreamNumberIsAccepted() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, Long.MAX_VALUE, "")));

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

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

    @Override
    boolean isEndpointPart30() {
        return true;
    }

    abstract boolean isEndpointPart31();
}
