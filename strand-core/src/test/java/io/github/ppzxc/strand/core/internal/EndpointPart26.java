package io.github.ppzxc.strand.core.internal;

import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart26 extends EndpointPart25 {

    @Test
    void requestAfterReceivingCloseIsDroppedSilentlyWhileAPeerStreamKeepsTheConnectionOpen() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 3, "00010003000001")));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void requestAfterSendingCloseIsDroppedSilently() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void connectionClosesWhenTheLastPeerStreamEndsWhileClosing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));
        softly.assertThat(Drive.drainEvents(server)).isEmpty();

        Drive.receive(server, HexFrames.bytes("000000100004000000000001000000000000" + "0004"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void streamNumberAtOrBelowTheHighestPeerNumberClosesWithProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint pending = Handshake.established();
        Drive.receive(pending, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(pending);
        Drive.receive(pending, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(pending, 1)).isTrue();

        final Endpoint ended = Handshake.established();
        Drive.receive(ended, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        ended.respond(1, 0, new byte[0]);
        Drive.drainMessages(ended);
        Drive.drainEvents(ended);
        Drive.receive(ended, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(ended, 1)).isTrue();

        final Endpoint skipped = Handshake.established();
        Drive.receive(skipped, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.drainEvents(skipped);
        Drive.receive(skipped, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(skipped, 5)).isTrue();

        final Endpoint refused =
                Handshake.establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));
        Drive.receive(refused, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.drainMessages(refused);
        Drive.receive(refused, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(refused, 5)).isTrue();
        softly.assertAll();
    }

    @Test
    void repeatedNumberWhileClosingClosesWithoutSendingClose() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));

        Observed.assertClosedSilently(server);
    }

    @Test
    void applicationFrameWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final long streamId : new long[] {0, 0x8000000000000001L}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, streamId, "")));

            Observed.assertClosedWithProtocolError(server);
        }
    }

    @Test
    void resetPayloadOtherThanFourBytesClosesWithProtocolError() {
        for (final String payload : new String[] {"", "000000", "0000000000"}) {
            final Endpoint server = Handshake.established();

            Drive.receive(
                    server,
                    HexFrames.bytes(
                            String.format(Locale.ROOT, "%08x00040000%016x00000000", 16 + payload.length() / 2, 1)
                                    + payload));

            Observed.assertClosedWithProtocolError(server);
        }
    }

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

    @Override
    boolean isEndpointPart25() {
        return true;
    }

    abstract boolean isEndpointPart26();
}
