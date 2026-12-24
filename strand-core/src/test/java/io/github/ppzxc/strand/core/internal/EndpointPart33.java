package io.github.ppzxc.strand.core.internal;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart33 extends EndpointPart32 {

    @Test
    void closeReceivedEndsDeferredRequestsImmediatelyAsNotProcessedBeforeTheAuthGate() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.client();
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0).kind() == Event.Kind.RESULT
                        && actual.get(0).streamId() == 0
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void connectionErrorReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        softly.assertThat(Observed.sent(server))
                .isEqualTo(HexFrames.RESET_REFUSED_1
                        + HexFrames.PROTOCOL_CLOSE.substring(
                                0, HexFrames.PROTOCOL_CLOSE.length() - HexFrames.NO_STREAM.length())
                        + "0000000000000001");
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void errorCloseFromTheApplicationReturnsUnhandedRequestsAsRefusedBeforeTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        softly.assertThat(Observed.sent(server))
                .isEqualTo(HexFrames.RESET_REFUSED_1 + "0000001c00030000000000000000000000000000" + "00000002"
                        + "0000000000000001");
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void connectionErrorDoesNotRefuseRequestsTheApplicationAlreadyReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        softly.assertThat(Observed.isClosedWithProtocolError(server, 1)).isTrue();
        softly.assertAll();
    }

    @Test
    void onlyUnhandedRequestsAreRefusedAndTheirRequestReceivedEventsAreWithheld() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        final List<Event> handed = Drive.drainEvents(server);
        softly.assertThat(handed).hasSize(2);
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 7, "")));

        server.close(ErrorCode.INTERNAL_ERROR);

        softly.assertThat(Observed.sent(server))
                .isEqualTo(HexFrames.RESET_REFUSED_5
                        + RESET_REFUSED_7
                        + HexFrames.closeWithLast(ErrorCode.INTERNAL_ERROR, 7));
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void abandoningTheWaitWhileClosingReturnsUnhandedRequestsAsRefusedThenCloses() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        Drive.drainEvents(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        softly.assertThat(Drive.drainMessages(server)).isEmpty();

        server.abortClosing();

        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.RESET_REFUSED_5);
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void abandoningTheWaitDoesNothingUnlessTheConnectionIsClosing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        server.abortClosing();

        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void closeLastStreamIdEndsUndrainedRequestsAndTheirFramesAreNeverSent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        client.request(257, new byte[0]);

        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(1)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 1
                        && actual.get(0).streamId() == 3
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.NOT_PROCESSED::equals)
                                .orElse(false));
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart32() {
        return true;
    }

    abstract boolean isEndpointPart33();
}
