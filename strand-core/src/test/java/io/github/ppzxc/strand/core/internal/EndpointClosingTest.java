package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointClosingTest {

    @Test
    void lastResponseWhileClosingCompletesTheClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.receive(client, HexFrames.bytes(HexFrames.closeNoErrorLast(1)));
        softly.assertThat(Drive.drainEvents(client)).isEmpty();

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "")));

        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void requestAfterReceivingCloseIsDroppedSilentlyWhileAPeerStreamKeepsTheConnectionOpen() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 3, "00010003000001")));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void requestAfterSendingCloseIsDroppedSilently() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));

        Observed.assertOpenAndSilent(server);
    }

    @Test
    void connectionClosesWhenTheLastPeerStreamEndsWhileClosing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));
        softly.assertThat(Drive.drainEvents(server)).isEmpty();

        Drive.receive(server, HexFrames.bytes("000000100004000000000001000000000000" + "0004"));

        softly.assertThat(Observed.sent(server)).isEmpty();
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void repeatedNumberWhileClosingClosesWithoutSendingClose() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.receive(
                server, HexFrames.bytes("0000001c00030000000000000000000000000000" + "00000000" + HexFrames.NO_STREAM));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));

        Observed.assertClosedSilently(server);
    }

    @Test
    void lastRespondWhileClosingClosesTheConnection() {
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);
        server.close(0);
        Drive.drainMessages(server);

        server.respond(1, 0, new byte[0]);

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void deadlineOfTheLastPendingRequestWhileClosingClosesTheConnection() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0], 100);
        client.close(0);
        Drive.drainMessages(client);

        Drive.advance(client, 101);

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }

    @Test
    void lastCancelWhileClosingClosesTheConnection() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        client.close(0);
        Drive.drainMessages(client);

        client.cancel(1);

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
    }
}
