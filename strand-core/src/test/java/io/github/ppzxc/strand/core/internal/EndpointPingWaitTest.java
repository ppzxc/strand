package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPingWaitTest {

    @Test
    void pingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        final boolean openBeforeTimeout = Observed.isOpenAndSilent(server);
        Drive.advance(server, 2);

        assertThat(Arrays.asList(openBeforeTimeout, Observed.isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void clientPingWithoutAnAckClosesWithUnresponsiveAfterTheWait() {
        final Endpoint client = Endpoint.client(Handshake.ONE_SECOND);
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.drainMessages(client);

        Drive.advance(client, 1001);

        Observed.assertClosedUnresponsive(client);
    }

    @Test
    void anAckPingWithTheSamePayloadCancelsTheWait() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.advance(server, 999);
        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 5000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void anAckPingWithAnotherPayloadIsIgnoredAndTheWaitContinues() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes("ffffffffffffffff"));
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));
        final boolean openAfterOtherAck = Observed.isOpenAndSilent(server);
        Drive.advance(server, 1001);

        assertThat(Arrays.asList(openAfterOtherAck, Observed.isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void anUnsolicitedAckPingIsIgnored() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);

        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));
        Drive.advance(server, 5000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void overlappingPingsAreWaitedOnSeparately() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.advance(server, 600);
        server.ping(HexFrames.bytes("ffffffffffffffff"));
        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 500);
        final boolean openAfterExpiry = Observed.isOpenAndSilent(server);
        Drive.advance(server, 600);

        assertThat(Arrays.asList(openAfterExpiry, Observed.isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void oneAckEndsOnlyOneOfTwoPingsWithTheSamePayload() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.advance(server, 500);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.receive(server, HexFrames.bytes(HexFrames.PING_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 501);
        final boolean openAfterExpiry = Observed.isOpenAndSilent(server);
        Drive.advance(server, 500);

        assertThat(Arrays.asList(openAfterExpiry, Observed.isClosedUnresponsive(server)))
                .containsExactly(true, true);
    }

    @Test
    void pingWaitExpiringWhileClosingClosesWithoutAClosePendingRequestsFail() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(Handshake.ONE_SECOND);
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        client.request(257, new byte[0]);
        client.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.drainMessages(client);
        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.advance(client, 1001);

        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void pingWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(Observed.isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void helloAndPingWaitsAreIndependent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.serverAfterPreface(Handshake.ONE_SECOND);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.advance(server, 500);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.serverPassesAuthGate(server);
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(Observed.isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }
}
