package io.github.ppzxc.strand.core.internal;

import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart26 extends EndpointPart25 {

    @Test
    void requestAfterReceivingCloseIsDroppedSilentlyWhileAPeerStreamKeepsTheConnectionOpen() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));

        Drive.receive(server, bytes(requestFrame(258, 3, "00010003000001")));

        assertOpenAndSilent(server);
    }

    @Test
    void requestAfterSendingCloseIsDroppedSilently() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertOpenAndSilent(server);
    }

    @Test
    void connectionClosesWhenTheLastPeerStreamEndsWhileClosing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));
        softly.assertThat(Drive.drainEvents(server)).isEmpty();

        Drive.receive(server, bytes("000000100004000000000001000000000000" + "0004"));

        softly.assertThat(sent(server)).isEmpty();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void streamNumberAtOrBelowTheHighestPeerNumberClosesWithProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint pending = established();
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(pending);
        Drive.receive(pending, bytes(requestFrame(257, 1, "")));
        softly.assertThat(isClosedWithProtocolError(pending, 1)).isTrue();

        final Endpoint ended = established();
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        ended.respond(1, 0, new byte[0]);
        Drive.drainMessages(ended);
        Drive.drainEvents(ended);
        Drive.receive(ended, bytes(requestFrame(257, 1, "")));
        softly.assertThat(isClosedWithProtocolError(ended, 1)).isTrue();

        final Endpoint skipped = established();
        Drive.receive(skipped, bytes(requestFrame(257, 5, "")));
        Drive.drainEvents(skipped);
        Drive.receive(skipped, bytes(requestFrame(257, 3, "")));
        softly.assertThat(isClosedWithProtocolError(skipped, 5)).isTrue();

        final Endpoint refused = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));
        Drive.receive(refused, bytes(requestFrame(257, 5, "")));
        Drive.drainMessages(refused);
        Drive.receive(refused, bytes(requestFrame(257, 3, "")));
        softly.assertThat(isClosedWithProtocolError(refused, 5)).isTrue();
        softly.assertAll();
    }

    @Test
    void repeatedNumberWhileClosingClosesWithoutSendingClose() {
        final Endpoint server = established();
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.receive(server, bytes("0000001c00030000000000000000000000000000" + "00000000" + NO_STREAM));
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes(requestFrame(257, 3, "")));

        assertClosedSilently(server);
    }

    @Test
    void applicationFrameWithStreamIdZeroOrTopBitSetClosesWithProtocolError() {
        for (final long streamId : new long[] {0, 0x8000000000000001L}) {
            final Endpoint server = established();

            Drive.receive(server, bytes(requestFrame(257, streamId, "")));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void resetPayloadOtherThanFourBytesClosesWithProtocolError() {
        for (final String payload : new String[] {"", "000000", "0000000000"}) {
            final Endpoint server = established();

            Drive.receive(
                    server,
                    bytes(String.format(Locale.ROOT, "%08x00040000%016x00000000", 16 + payload.length() / 2, 1)
                            + payload));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void respondSendsTheResponseWithTheRequestTypeAndFreesTheSlot() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(1));
        Drive.receive(server, bytes(requestFrame(258, 1, "")));
        Drive.drainEvents(server);

        server.respond(1, 0, new byte[0]);
        server.respond(1, 0, new byte[0]);

        softly.assertThat(sent(server)).isEqualTo("00000010010200000000000000000001" + "0000" + "0000");
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart25() {
        return true;
    }

    abstract boolean isEndpointPart26();
}
