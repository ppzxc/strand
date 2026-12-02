package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart23 extends EndpointPart22 {

    @Test
    void idlePingContinuesWhileClosing() {
        final Endpoint server = establishedWith(IDLE_ONE_SECOND);
        server.request(257, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, bytes(closeNoErrorLast(2)));
        Drive.drainMessages(server);

        Drive.advance(server, 1000);

        assertThat(sent(server)).hasSize(40 + 16);
    }

    @Test
    void helloWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(ONE_SECOND);
        Drive.receive(server, bytes(PREFACE));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void pingWaitStartsWhenTheFrameIsDrainedNotWhenItIsQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(ONE_SECOND);
        server.ping(bytes(PING_PAYLOAD));

        Drive.advance(server, 5000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.drainMessages(server);
        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void closeWithExcessiveUseSendsThatCodeAndClosesTheTransport() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        server.close(ErrorCode.EXCESSIVE_USE);

        softly.assertThat(sent(server)).isEqualTo("0000001c00030000000000000000000000000000" + "00000005" + NO_STREAM);
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void resetWithCloseOnlyOrReservedCodesIsTreatedAsAnyOtherReset() {
        final SoftAssertions softly = new SoftAssertions();
        for (final String code : new String[] {"00000005", "00000006", "00000007", "00000008", "ffffffff"}) {
            final Endpoint client = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(client, bytes(HELLO));
            Drive.receive(client, bytes(HELLO_ACK));
            clientPassesAuthGate(client);
            client.request(257, emptyBody());
            Drive.drainMessages(client);

            Drive.receive(client, bytes("00000014000400000000000000000001" + "0000" + "0000" + code));

            softly.assertThat(Drive.drainEvents(client)).singleElement().satisfies(event -> {
                softly.assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                softly.assertThat(event.status()).isEqualTo(Status.INTERNAL);
            });
            softly.assertThat(isOpenAndSilent(client)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void helloAndPingWaitsAreIndependent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverAfterPreface(ONE_SECOND);
        Drive.receive(server, bytes(HELLO));
        Drive.advance(server, 500);
        server.ping(bytes(PING_PAYLOAD));
        Drive.receive(server, bytes(HELLO_ACK));
        serverPassesAuthGate(server);
        Drive.drainMessages(server);

        Drive.advance(server, 999);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.advance(server, 2);

        softly.assertThat(isClosedUnresponsive(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void firstFrameOfAPeerStreamIsReportedAsAReceivedRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));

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
        final Endpoint server = established();
        Drive.receive(server, bytes("0000001001010000000000000000000100000000"));
        Drive.drainEvents(server);

        Drive.receive(server, bytes("000000140004ff0000000000000000010000000000000004"));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RESET);
        Drive.receive(server, bytes("0000001001010000000000000000000300000000"));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart22() {
        return true;
    }

    abstract boolean isEndpointPart23();
}
