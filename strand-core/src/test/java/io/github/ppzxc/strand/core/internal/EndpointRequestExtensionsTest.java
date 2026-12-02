package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointRequestExtensionsTest extends EndpointRequestExtensionsPart0 {
    @Override
    boolean isEndpointRequestExtensionsPart0() {
        return true;
    }

    @Test
    void invalidKnownExtensionValueIsRejected() {
        final Endpoint client = establishedClient();

        final byte[] badTimeout = EndpointTest.bytes("000100020001");

        assertThatThrownBy(() -> client.request(TYPE, NO_BYTES, 0, badTimeout))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void receivedRequestExposesItsExtensionsAndBody() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        final byte[] frame = Frames.request(TYPE, 1, new byte[] {7, 8}, EXTENSIONS);

        Drive.receive(server, frame);

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).hasSize(1);
        softly.assertThat(events.get(0).extensions()).isEqualTo(EXTENSIONS);
        softly.assertThat(events.get(0).body()).isEqualTo(new byte[] {7, 8});
        softly.assertAll();
    }

    @Test
    void receivedRequestWithoutExtensionsHasEmptyExtensions() {
        final Endpoint server = establishedServer();

        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));

        assertThat(Drive.drainEvents(server).get(0).extensions()).isEmpty();
    }

    @Test
    void refusingADeliveredRequestSendsResetRefusedAndFreesTheStream() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.drainMessages(server);

        server.refuseRequest(1);

        final List<OutboundMessage> sent = Drive.drainMessages(server);
        softly.assertThat(sent).hasSize(1);
        softly.assertThat(sent.get(0).bytes()).isEqualTo(Frames.reset(1, ErrorCode.REFUSED));

        server.respond(1, 0, NO_BYTES);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void refusingAnUnknownStreamDoesNothing() {
        final Endpoint server = establishedServer();

        server.refuseRequest(99);

        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void respondReportsWhetherTheResponseWasAccepted() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.drainMessages(server);

        softly.assertThat(server.respond(1, 0, NO_BYTES)).isTrue();
        softly.assertThat(server.respond(1, 0, NO_BYTES)).isFalse();
        softly.assertThat(server.respond(99, 0, NO_BYTES)).isFalse();
        softly.assertAll();
    }

    @Test
    void respondToARequestThePeerResetIsNotAccepted() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        Drive.receive(server, Frames.request(TYPE, 1, NO_BYTES));
        Drive.drainEvents(server);
        Drive.receive(server, Frames.reset(1, ErrorCode.CANCEL));
        Drive.drainMessages(server);

        softly.assertThat(server.respond(1, 0, NO_BYTES)).isFalse();
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }
}
