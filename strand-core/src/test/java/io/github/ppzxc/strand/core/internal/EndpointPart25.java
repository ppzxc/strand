package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

abstract class EndpointPart25 extends EndpointPart24 {

    @Test
    void malformedRequestExtensionsCloseWithProtocolError() {
        final String[] malformed = {
            unknownTlv(MAX_EXTENSIONS - 3),
            "0004000000090008",
            "000900000000",
            "7777000161" + "7777000162",
            "00010004000000010001000400000001",
            "00"
        };
        for (final String extensions : malformed) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.appFrame(1, 0, extensions)));

            Observed.assertClosedWithProtocolError(server);
        }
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
    void invalidDefinedExtensionValuesAreAnsweredInvalidArgumentAndNotDelivered() {
        final SoftAssertions softly = new SoftAssertions();
        final String[] invalid = {"00010003000001", "000100050000000001", "00030000", "00030041" + keyBytes(65)};
        for (final String extensions : invalid) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, 1, extensions)));

            softly.assertThat(Observed.sent(server)).isEqualTo("00000010010100030000000000000001" + "0000" + "0000");
            softly.assertThat(Observed.isOpenAndSilent(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void definedExtensionValuesOnTheBoundariesAreDelivered() {
        final String[] valid = {"000100040000" + "0001", "00030001" + "6b", "00030040" + keyBytes(64), "0002000161"};
        int streamId = 1;
        final Endpoint server = Handshake.established();
        for (final String extensions : valid) {
            Drive.receive(server, HexFrames.bytes(HexFrames.requestFrame(257, streamId, extensions)));
            streamId += 2;
        }

        assertThat(Observed.kinds(server)).hasSize(valid.length);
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

    @Override
    boolean isEndpointPart24() {
        return true;
    }

    abstract boolean isEndpointPart25();
}
