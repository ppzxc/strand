package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointReceivedCloseTest {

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
    void closeAfterCloseWasReceivedSendsNothing() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        server.close(ErrorCode.NO_ERROR);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void receivedNoErrorCloseSendsNothing() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void closeWithLastStreamIdHighBitSetIsMalformedAndClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(0x8000000000000001L)));

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        final List<Event> events = Drive.drainEvents(client);
        softly.assertThat(events)
                .matches(actual -> actual.size() == 2
                        && actual.get(0)
                                .certainty()
                                .map(Certainty.UNKNOWN::equals)
                                .orElse(false)
                        && actual.get(1).kind() == Event.Kind.CLOSED);
        softly.assertAll();
    }

    private static Endpoint serverWithPendingRequestAfterClose() {
        final Endpoint server = Handshake.established();
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        return server;
    }
}
