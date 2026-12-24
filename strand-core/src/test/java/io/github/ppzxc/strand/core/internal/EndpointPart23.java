package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart23 extends EndpointPart22 {

    @Test
    void idlePingContinuesWhileClosing() {
        final Endpoint server = Handshake.establishedWith(IDLE_ONE_SECOND);
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.closeNoErrorLast(2)));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertThat(Observed.sent(server)).hasSize(40 + 16);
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
    void closeWithExcessiveUseSendsThatCodeAndClosesTheTransport() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        server.close(ErrorCode.EXCESSIVE_USE);

        softly.assertThat(Observed.sent(server))
                .isEqualTo("0000001c00030000000000000000000000000000" + "00000005" + HexFrames.NO_STREAM);
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void resetWithCloseOnlyOrReservedCodesIsTreatedAsAnyOtherReset() {
        final SoftAssertions softly = new SoftAssertions();
        for (final String code : new String[] {"00000005", "00000006", "00000007", "00000008", "ffffffff"}) {
            final Endpoint client = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
            Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
            Handshake.clientPassesAuthGate(client);
            client.request(257, HexFrames.emptyBody());
            Drive.drainMessages(client);

            Drive.receive(client, HexFrames.bytes("00000014000400000000000000000001" + "0000" + "0000" + code));

            softly.assertThat(Drive.drainEvents(client)).singleElement().satisfies(event -> {
                softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                softly.assertThat(event.status()).isEqualTo(Status.INTERNAL);
            });
            softly.assertThat(Observed.isOpenAndSilent(client)).isTrue();
        }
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

    @Test
    void firstFrameOfAPeerStreamIsReportedAsAReceivedRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes("0000001001010000000000000000000100000000"));

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).kind()).isEqualTo(Event.Kind.REQUEST_RECEIVED);
        softly.assertThat(events.get(0).streamId()).isEqualTo(1);
        softly.assertThat(events.get(0).type()).isEqualTo(257);
        softly.assertAll();
    }

    @Test
    void resetWithAnyFlagsFreesThePeerStreamSoItCanBeOpenedAgain() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.established();
        Drive.receive(server, HexFrames.bytes("0000001001010000000000000000000100000000"));
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes("000000140004ff0000000000000000010000000000000004"));
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RESET);
        Drive.receive(server, HexFrames.bytes("0000001001010000000000000000000300000000"));

        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart22() {
        return true;
    }

    abstract boolean isEndpointPart23();
}
