package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

abstract class EndpointPart13 extends EndpointPart12 {

    @Test
    void authBeforeThePeerAckClosesWithProtocolErrorBecauseItIsNotReserved() {
        final Endpoint server = Handshake.serverAfterPreface();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes("00000010" + "0005" + "0000" + "0000000000000000" + "00000000"));

        Observed.assertClosedWithProtocolError(server);
    }

    @Test
    void closeIsAcceptedBeforeThePeerAck() {
        final Endpoint noError = Handshake.serverAfterPreface();
        Drive.receive(noError, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(noError);
        final Endpoint error = Handshake.serverAfterPreface();
        Drive.receive(error, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(error);

        Drive.receive(noError, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.receive(error, HexFrames.bytes(HexFrames.PROTOCOL_CLOSE));

        assertThat(isClosedSilently(noError) && isClosedSilently(error)).isTrue();
    }

    @Test
    void aMalformedCloseIsTreatedAsAReceivedCloseAndClosesWithoutSending() {
        final Endpoint server = Handshake.established();

        Drive.receive(
                server, HexFrames.bytes("00000013 0003 00 00 0000000000000000 0000 0000 000000".replace(" ", "")));

        Observed.assertClosedSilently(server);
    }

    @Test
    void anErrorCloseClosesImmediatelyEvenWithPendingRequests() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.PROTOCOL_CLOSE));

        final List<OutboundMessage> messages = Drive.drainMessages(server);
        final List<Event> events = Drive.drainEvents(server);
        assertThat(Arrays.asList(
                        messages.isEmpty(),
                        events.size(),
                        events.get(0).kind(),
                        events.get(0).streamId(),
                        events.get(0).status(),
                        events.get(1).kind()))
                .containsExactly(true, 2, Event.Kind.RESULT, 2L, Status.UNAVAILABLE, Event.Kind.CLOSED);
    }

    @Test
    void receivingCloseLeavesTheConnectionOpenUntilFurtherInput() {
        Observed.assertOpenAndSilent(serverWithPendingRequestAfterClose());
    }

    @Test
    void connectionErrorAfterCloseWasReceivedSendsNoClose() {
        final Endpoint server = serverWithPendingRequestAfterClose();
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes("00000010 0002 00 00 0000000000000000 0000 0000"));

        assertThat(Arrays.asList(Drive.drainMessages(server).isEmpty(), Observed.kinds(server)))
                .containsExactly(true, Arrays.asList(Event.Kind.RESULT, Event.Kind.CLOSED));
    }

    @Test
    void noErrorCloseWithoutPendingRequestsClosesAtOnce() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        Observed.assertClosedSilently(server);
    }

    @Test
    void serverRemainsOpenJustBeforeTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 999);

        Observed.assertOpenAndSilent(server);
    }

    @Override
    boolean isEndpointPart12() {
        return true;
    }

    abstract boolean isEndpointPart13();
}
