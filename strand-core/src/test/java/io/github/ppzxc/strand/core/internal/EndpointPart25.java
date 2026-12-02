package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Collections;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason = "Repeated hex fragments are independent wire-protocol fixtures with exact expected bytes.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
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
            final Endpoint server = established();

            Drive.receive(server, bytes(appFrame(1, 0, extensions)));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void requestOfAnUnknownTypeIsAnsweredUnimplementedWithTheSameType() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, bytes(requestFrame(258, 1, "")));

        softly.assertThat(sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        Drive.receive(server, bytes(requestFrame(257, 3, "")));
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void clientAlsoAnswersAnUnknownTypeRequestFromTheServer() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults().knownTypes(Collections.singleton(257)));
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        clientPassesAuthGate(client);
        Drive.drainMessages(client);

        Drive.receive(client, bytes(requestFrame(258, 2, "")));

        assertThat(sent(client)).isEqualTo("000000100102000c00000000000000020000" + "0000");
    }

    @Test
    void invalidDefinedExtensionValuesAreAnsweredInvalidArgumentAndNotDelivered() {
        final SoftAssertions softly = new SoftAssertions();
        final String[] invalid = {"00010003000001", "000100050000000001", "00030000", "00030041" + keyBytes(65)};
        for (final String extensions : invalid) {
            final Endpoint server = established();

            Drive.receive(server, bytes(requestFrame(257, 1, extensions)));

            softly.assertThat(sent(server)).isEqualTo("00000010010100030000000000000001" + "0000" + "0000");
            softly.assertThat(isOpenAndSilent(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void definedExtensionValuesOnTheBoundariesAreDelivered() {
        final String[] valid = {"000100040000" + "0001", "00030001" + "6b", "00030040" + keyBytes(64), "0002000161"};
        int streamId = 1;
        final Endpoint server = established();
        for (final String extensions : valid) {
            Drive.receive(server, bytes(requestFrame(257, streamId, extensions)));
            streamId += 2;
        }

        assertThat(kinds(server)).hasSize(valid.length);
    }

    @Test
    void unknownTypeIsCheckedBeforeExtensionValues() {
        final Endpoint server = establishedKnowing(257);

        Drive.receive(server, bytes(requestFrame(258, 1, "00010003000001")));

        assertThat(sent(server)).isEqualTo("000000100102000c00000000000000010000" + "0000");
    }

    @Test
    void requestOverTheConcurrentStreamLimitIsRefusedBeforeItsTypeOrExtensionValuesAreSeen() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(
                EndpointConfig.defaults().maxConcurrentStreams(1).knownTypes(Collections.singleton(257)));
        Drive.receive(server, bytes(requestFrame(257, 1, "")));
        Drive.drainEvents(server);

        Drive.receive(server, bytes(requestFrame(258, 3, "")));
        Drive.receive(server, bytes(requestFrame(257, 5, "00010003000001")));

        softly.assertThat(sent(server)).isEqualTo(RESET_REFUSED_3 + RESET_REFUSED_5);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void everyRequestIsRefusedWhenTheLimitIsZero() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedWith(EndpointConfig.defaults().maxConcurrentStreams(0));

        Drive.receive(server, bytes(requestFrame(257, 1, "")));

        softly.assertThat(sent(server)).isEqualTo(RESET_REFUSED_1);
        softly.assertThat(isOpenAndSilent(server)).isTrue();
        softly.assertAll();
    }

    @Override
    boolean isEndpointPart24() {
        return true;
    }

    abstract boolean isEndpointPart25();
}
