package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointFrameExtensionsTest {

    private static final int MAX_EXTENSIONS = 8192;

    @Test
    void responseExtensionsAreOnlyFormatCheckedAndTheirContentIsIgnored() {
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "00010003000001")));

        assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT);
    }

    @Test
    void responseWithMalformedExtensionsClosesAndFailsThePendingRequest() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Handshake.establishedClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);

        Drive.receive(client, HexFrames.bytes(HexFrames.appFrame(1, 0, "00090001610009000162")));

        softly.assertThat(Observed.sent(client)).isEqualTo(HexFrames.PROTOCOL_CLOSE);
        softly.assertThat(Observed.kinds(client)).containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void requestWithUnknownExtensionTagIsDeliveredEvenWhenItFillsTheLimit() {
        for (final int valueLength : new int[] {3, MAX_EXTENSIONS - 4}) {
            final Endpoint server = Handshake.established();

            Drive.receive(server, HexFrames.bytes(HexFrames.appFrame(1, 0, unknownTlv(valueLength))));

            assertThat(Observed.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        }
    }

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

    private static String unknownTlv(final int valueLength) {
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < valueLength; i++) {
            value.append("00");
        }
        return String.format(Locale.ROOT, "7777%04x%s", valueLength, value);
    }

    private static String keyBytes(final int count) {
        final StringBuilder hex = new StringBuilder();
        for (int i = 0; i < count; i++) {
            hex.append("6b");
        }
        return hex.toString();
    }
}
