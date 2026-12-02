package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart13 extends EndpointPart12 {

    @Test
    void authBeforeThePeerAckClosesWithProtocolErrorBecauseItIsNotReserved() {
        final Endpoint server = serverAfterPreface();
        Drive.receive(server, bytes(HELLO));
        Drive.drainMessages(server);

        Drive.receive(server, bytes("00000010" + "0005" + "0000" + "0000000000000000" + "00000000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void closeIsAcceptedBeforeThePeerAck() {
        final Endpoint noError = serverAfterPreface();
        Drive.receive(noError, bytes(HELLO));
        Drive.drainMessages(noError);
        final Endpoint error = serverAfterPreface();
        Drive.receive(error, bytes(HELLO));
        Drive.drainMessages(error);

        Drive.receive(noError, bytes(CLOSE_NO_ERROR));
        Drive.receive(error, bytes(PROTOCOL_CLOSE));

        assertThat(isClosedSilently(noError) && isClosedSilently(error)).isTrue();
    }

    @Test
    void aMalformedCloseIsTreatedAsAReceivedCloseAndClosesWithoutSending() {
        final Endpoint server = established();

        Drive.receive(server, bytes("00000013 0003 00 00 0000000000000000 0000 0000 000000".replace(" ", "")));

        assertClosedSilently(server);
    }

    @Test
    void anErrorCloseClosesImmediatelyEvenWithPendingRequests() {
        final Endpoint server = established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(PROTOCOL_CLOSE));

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
        assertOpenAndSilent(serverWithPendingRequestAfterClose());
    }

    @Test
    void connectionErrorAfterCloseWasReceivedSendsNoClose() {
        final Endpoint server = serverWithPendingRequestAfterClose();
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, bytes("00000010 0002 00 00 0000000000000000 0000 0000"));

        assertThat(Arrays.asList(Drive.drainMessages(server).isEmpty(), kinds(server)))
                .containsExactly(true, Arrays.asList(Event.Kind.RESULT, Event.Kind.CLOSED));
    }

    @Test
    void noErrorCloseWithoutPendingRequestsClosesAtOnce() {
        final Endpoint server = established();

        Drive.receive(server, bytes(CLOSE_NO_ERROR));

        assertClosedSilently(server);
    }

    @Test
    void serverRemainsOpenJustBeforeTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 999);

        assertOpenAndSilent(server);
    }

    @Override
    boolean isEndpointPart12() {
        return true;
    }

    abstract boolean isEndpointPart13();
}
