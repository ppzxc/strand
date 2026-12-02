package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart17 extends EndpointPart16 {

    @Test
    void deferredRequestsWaitForAuthGate() {
        assertThat(Drive.drainEvents(clientWithDeferredRequestsAfterHelloAck())).isEmpty();
    }

    @Test
    void deferredRequestsAfterNumberExhaustionAreFailedLocallyEachOnce() {
        final Endpoint client = clientWithDeferredRequestsAfterHelloAck();
        Drive.receive(client, bytes(AUTH_ACK));

        final List<Event> events = Drive.drainEvents(client);
        assertThat(Arrays.asList(
                        events.stream().map(Event::kind).collect(Collectors.toList()),
                        events.stream()
                                .skip(1)
                                .allMatch(event -> event.status() == Status.UNAVAILABLE && event.streamId() == 0),
                        sent(client)))
                .containsExactly(
                        Arrays.asList(Event.Kind.AUTHENTICATED, Event.Kind.RESULT, Event.Kind.RESULT),
                        true,
                        HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void deferredPingKeepsItsPlaceAmongDeferredRequestsWhenTheGateOpens() {
        final Endpoint before = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(before);
        before.request(257, new byte[0]);
        before.ping(bytes(PING_PAYLOAD));
        before.request(257, new byte[0]);
        Drive.receive(before, bytes(HELLO));
        Drive.receive(before, bytes(HELLO_ACK));
        Drive.receive(before, bytes(AUTH_ACK));

        final Endpoint after = Endpoint.client(EndpointConfig.defaults().nextStreamId(Long.MAX_VALUE));
        Drive.drainMessages(after);
        after.request(257, new byte[0]);
        after.request(257, new byte[0]);
        after.ping(bytes(PING_PAYLOAD));
        Drive.receive(after, bytes(HELLO));
        Drive.receive(after, bytes(HELLO_ACK));
        Drive.receive(after, bytes(AUTH_ACK));

        final String pingFrame = "0000001800020000000000000000000000000000" + "0102030405060708";
        assertThat(Arrays.asList(sent(before), sent(after)))
                .containsExactly(
                        HELLO_ACK + AUTH_ANONYMOUS + pingFrame + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR,
                        HELLO_ACK + AUTH_ANONYMOUS + requestFrame(257, Long.MAX_VALUE, "") + CLOSE_NO_ERROR);
    }

    @Test
    void pingSendsTheEightBytes() {
        final Endpoint server = established();

        server.ping(bytes(PING_PAYLOAD));

        assertThat(sent(server)).isEqualTo("0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void pingWaitsBeforeTheServerReceivesHello() {
        assertOpenAndSilent(serverWithDeferredPing());
    }

    @Test
    void pingWaitsUntilTheAuthGateOpens() {
        assertThat(sent(serverAfterHelloAckWithDeferredPing())).isEqualTo(HELLO_ACK);
    }

    @Test
    void authGateFlushesTheDeferredPing() {
        final Endpoint server = serverAfterHelloAckWithDeferredPing();
        Drive.drainMessages(server);

        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        assertThat(sent(server)).isEqualTo(AUTH_ACK + "0000001800020000000000000000000000000000" + "0102030405060708");
    }

    @Test
    void closeSendsCloseAndClosesWhenNothingIsPending() {
        final Endpoint server = serverAfterPreface();

        server.close(ErrorCode.NO_ERROR);

        assertThat(Arrays.asList(sent(server), kinds(server)))
                .containsExactly(CLOSE_NO_ERROR, Collections.singletonList(Event.Kind.CLOSED));
    }

    @Override
    boolean isEndpointPart16() {
        return true;
    }

    abstract boolean isEndpointPart17();
}
