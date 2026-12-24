package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointPeerRequestTest {

    private static final String RESET_REFUSED_3 = "00000014000400000000000000000003" + "0000" + "0000" + "00000003";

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

    @Test
    void requestOfAnUnknownTypeIsAnsweredUnimplementedWithTheSameType() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 1, "")));

        softly.assertThat(Observed.sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void clientAlsoAnswersAnUnknownTypeRequestFromTheServer() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().knownTypes(Collections.singleton(257)));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO));
        Drive.receive(client, HexFrames.bytes(HexFrames.HELLO_ACK));
        Handshake.clientPassesAuthGate(client);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.requestFrame(258, 2, "")));

        assertThat(Observed.sent(client)).isEqualTo("000000100102000c00000000000000020000" + "0000");
    }

    @Test
    void unknownTypeIsCheckedBeforeExtensionValues() {
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 1, "00010003000001")));

        assertThat(Observed.sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
    }

    @Test
    void requestOverTheConcurrentStreamLimitIsRefusedBeforeItsTypeOrExtensionValuesAreSeen() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Handshake.establishedWith(
                EndpointConfig.defaults().maxConcurrentStreams(1).knownTypes(Collections.singleton(257)));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(server);

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(258, 3, "")));
        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 5, "00010003000001")));

        softly.assertThat(Observed.sent(server)).isEqualTo(RESET_REFUSED_3 + HexFrames.RESET_REFUSED_5);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void everyRequestIsRefusedWhenTheLimitIsZero() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server =
                Handshake.establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));

        softly.assertThat(Observed.sent(server)).isEqualTo(HexFrames.RESET_REFUSED_1);
        softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void streamNumberAtOrBelowTheHighestPeerNumberClosesWithProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint pending = Handshake.established();
        Drive.receive(pending, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        Drive.drainEvents(pending);
        Drive.receive(pending, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(pending, 1)).isTrue();

        final Endpoint ended = Handshake.established();
        Drive.receive(ended, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        ended.respond(1, 0, new byte[0]);
        Drive.drainMessages(ended);
        Drive.drainEvents(ended);
        Drive.receive(ended, HexFrames.bytes(HexFrames.requestFrame(257, 1, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(ended, 1)).isTrue();

        final Endpoint skipped = Handshake.established();
        Drive.receive(skipped, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.drainEvents(skipped);
        Drive.receive(skipped, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(skipped, 5)).isTrue();

        final Endpoint refused =
                Handshake.establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));
        Drive.receive(refused, HexFrames.bytes(HexFrames.requestFrame(257, 5, "")));
        Drive.drainMessages(refused);
        Drive.receive(refused, HexFrames.bytes(HexFrames.requestFrame(257, 3, "")));
        softly.assertThat(Observed.isClosedWithProtocolError(refused, 5)).isTrue();
        softly.assertAll();
    }

    @Test
    void largestStreamNumberIsAccepted() {
        final Endpoint server = Handshake.established();

        Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, Long.MAX_VALUE, "")));

        assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    private static Endpoint establishedKnowing(final int... types) {
        final Set<Integer> known = new HashSet<>();
        for (final int type : types) {
            known.add(type);
        }
        return Handshake.establishedWith(EndpointConfig.defaults().knownTypes(known));
    }
}
