package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class EndpointDeferredRequestTest {

    @Test
    void requestWaitsBeforeTheServerReceivesHello() {
        Observed.assertOpenAndSilent(serverWithDeferredRequest());
    }

    @Test
    void requestWaitsUntilTheAuthGateOpens() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredRequest() {
        final Endpoint server = serverAfterHelloAckWithDeferredRequest();
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.AUTH_ANONYMOUS));

        assertThat(Observed.sent(server)).isEqualTo(HexFrames.AUTH_ACK + "0000001001010000000000000000000200000000");
    }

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

    private static Endpoint serverWithDeferredRequest() {
        final Endpoint server = Handshake.serverAfterPreface();
        server.request(257, new byte[0]);
        return server;
    }

    private static Endpoint serverAfterHelloAckWithDeferredRequest() {
        final Endpoint server = serverWithDeferredRequest();
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        return server;
    }

    private static Endpoint clientWithDeferredRequestsAfterHelloAck() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(client);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.request(257, new byte[0]);
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        return client;
    }
}
