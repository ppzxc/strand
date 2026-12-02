package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart21 extends EndpointPart20 {

    @Test
    void pingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        final boolean openBeforeTimeout = isOpenAndSilent(server);
        Drive.advance(server, 2);

        assertThat(Arrays.asList(openBeforeTimeout, isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void clientPingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint client = Endpoint.client(ONE_SECOND);
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        client.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(client);

        Drive.advance(client, 1001);

        assertClosedUnresponsive(client);
    }

    @Test
    void anAckPingWithTheSamePayloadCancelsTheWait() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 999);
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 5000);

        assertOpenAndSilent(server);
    }

    @Test
    void anAckPingWithAnotherPayloadIsIgnoredAndTheWaitContinues() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes("ffffffffffffffff"));
        Drive.drainMessages(server);

        Drive.receive(server, bytes(PING_ACK));
        final boolean openAfterOtherAck = isOpenAndSilent(server);
        Drive.advance(server, 1001);

        assertThat(Arrays.asList(openAfterOtherAck, isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void anUnsolicitedAckPingIsIgnored() {
        final Endpoint server = establishedWith(ONE_SECOND);

        Drive.receive(server, bytes(PING_ACK));
        Drive.advance(server, 5000);

        assertOpenAndSilent(server);
    }

    @Test
    void overlappingPingsAreWaitedOnSeparately() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 600);
        server.ping(bytes("ffffffffffffffff"));
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 500);
        final boolean openAfterExpiry = isOpenAndSilent(server);
        Drive.advance(server, 600);

        assertThat(Arrays.asList(openAfterExpiry, isClosedUnresponsive(server))).containsExactly(true, true);
    }

    @Test
    void oneAckEndsOnlyOneOfTwoPingsWithTheSamePayload() {
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));
        Drive.advance(server, 500);
        server.ping(bytes(PING_PAYLOAD));
        Drive.receive(server, bytes(PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 501);
        final boolean openAfterExpiry = isOpenAndSilent(server);
        Drive.advance(server, 500);

        assertThat(Arrays.asList(openAfterExpiry, isClosedUnresponsive(server))).containsExactly(true, true);
    }

    @Test
    void pingWaitExpiringWhileClosingClosesWithoutAClosePendingRequestsFail() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(ONE_SECOND);
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.ping(bytes(PING_PAYLOAD));
        Drive.drainMessages(client);
        Drive.receive(client, bytes(closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.advance(client, 1001);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart20() {
        return true;
    }

    abstract boolean isEndpointPart21();
}
