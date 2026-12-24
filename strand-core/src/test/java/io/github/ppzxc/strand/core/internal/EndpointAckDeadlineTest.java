package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointAckDeadlineTest {

    @Test
    void serverRemainsOpenJustBeforeTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 999);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void serverClosesAfterTheAckDeadline() {
        final Endpoint server = serverAwaitingAck();

        Drive.advance(server, 1001);

        Observed.assertClosedUnresponsive(server);
    }

    @Test
    void theAckCancelsTheWait() {
        final Endpoint server = Handshake.serverAfterPreface(
                EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(Long.MAX_VALUE / 2));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.advance(server, 999);
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO_ACK));
        Drive.drainMessages(server);

        Drive.advance(server, 10_000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void theWaitStartsWhenTheHelloIsSent() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.advance(server, 5000);
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));
        Drive.drainMessages(server);

        Drive.advance(server, 999);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void noClockEffectOnceClosed() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, HexFrames.bytes(HexFrames.CLOSE_NO_ERROR));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.advance(server, 5000);

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void closeDropsTheWait() {
        final Endpoint server = serverAfterCloseDuringWait();

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void closeDuringTheWaitEndsThePingAndRequest() {
        final Endpoint server = serverAfterCloseDuringWait();

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void helloWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(Handshake.ONE_SECOND);
        Drive.receive(server, HexFrames.bytes(HexFrames.PREFACE));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(Observed.isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    private static Endpoint serverAwaitingAck() {
        final Endpoint server =
                Handshake.serverAfterPreface(EndpointConfig.defaults().ackTimeoutMs(1000));
        Drive.receive(server, HexFrames.bytes(HexFrames.HELLO));
        Drive.drainMessages(server);
        return server;
    }

    private static Endpoint serverAfterCloseDuringWait() {
        final Endpoint server = Handshake.establishedWith(Handshake.ONE_SECOND);
        server.ping(HexFrames.bytes(HexFrames.PING_PAYLOAD));
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        Drive.drainEvents(server);

        Drive.advance(server, 2000);
        return server;
    }
}
