package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

abstract class EndpointPart17 extends EndpointPart16 {

    @Test
    void deferredRequestsWaitForAuthGate() {
        assertThat(Drive.drainEvents(clientWithDeferredRequestsAfterHelloAck())).isEmpty();
    }

    @Test
    void deferredRequestsAfterNumberExhaustionAreFailedLocallyEachOnce() {
        final Endpoint client = clientWithDeferredRequestsAfterHelloAck();
        Drive.receive(client, HexFrames.bytes(HexFrames.AUTH_ACK));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.asList(
                        events.stream().map(Event::kind).collect(Collectors.toList()),
                        events.stream()
                                .skip(1)
                                .allMatch(event -> event.status() == Status.UNAVAILABLE && event.streamId() == 0),
                        Observed.sent(client)))
                .containsExactly(
                        Arrays.asList(Event.Kind.AUTHENTICATED, Event.Kind.RESULT, Event.Kind.RESULT),
                        true,
                        HexFrames.HELLO_ACK
                                + HexFrames.AUTH_ANONYMOUS
                                + HexFrames.requestFrame(257, Long.MAX_VALUE, "")
                                + HexFrames.CLOSE_NO_ERROR);
    }

    @Test
    void deferredPingKeepsItsPlaceAmongDeferredRequestsWhenTheGateOpens() {
        final Endpoint before = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(before);
        before.request(257, new byte[0]);
        before.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        before.request(257, new byte[0]);
        Drive.receive(before, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(before, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(before, HexFrames.bytes(HexFrames.AUTH_ACK));

        final Endpoint after = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(after);
        after.request(257, new byte[0]);
        after.request(257, new byte[0]);
        after.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.receive(after, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(after, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.receive(after, HexFrames.bytes(HexFrames.AUTH_ACK));

        final String pingFrame = "0000001800020000000000000000000000000000" + "0102030405060708";
        assertThat(Arrays.asList(Observed.sent(before), Observed.sent(after)))
                .containsExactly(
                        HexFrames.HELLO_ACK
                                + HexFrames.AUTH_ANONYMOUS
                                + pingFrame
                                + HexFrames.requestFrame(257, Long.MAX_VALUE, "")
                                + HexFrames.CLOSE_NO_ERROR,
                        HexFrames.HELLO_ACK
                                + HexFrames.AUTH_ANONYMOUS
                                + HexFrames.requestFrame(257, Long.MAX_VALUE, "")
                                + HexFrames.CLOSE_NO_ERROR);
    }

    @Test
    void pingSendsTheEightBytes() {
        final Endpoint server = Handshake.established();

        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        assertThat(Observed.sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void pingWaitsBeforeTheServerReceivesHello() {
        Observed.assertOpenAndSilent(serverWithDeferredPing());
    }

    @Test
    void pingWaitsUntilTheAuthGateOpens() {
        assertThat(Observed.sent(serverAfterHelloAckWithDeferredPing())).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredPing() {
        final Endpoint server = serverAfterHelloAckWithDeferredPing();
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Observed.sent(server))
                .isEqualTo(HexFrames.AUTH_ACK + "0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void closeSendsCloseAndClosesWhenNothingIsPending() {
        final Endpoint server = Handshake.serverAfterPreface();

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(Observed.sent(server), Observed.kinds(server)))
                .containsExactly(HexFrames.CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Override
    boolean isEndpointPart16() {
        return true;
    }

    abstract boolean isEndpointPart17();
}
