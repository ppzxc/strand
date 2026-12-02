package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointResponseBeforeHandoffPart0 {

    static final int REQUEST_TYPE = 257;
    static final long STREAM = 2;

    static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainEvents(server);
        Drive.drainMessages(server);
        return server;
    }

    static byte[] response() {
        return Frames.response(REQUEST_TYPE, STREAM, 0);
    }

    static byte[] reset(final int errorCode) {
        return Frames.reset(STREAM, errorCode);
    }

    static String sent(final Endpoint endpoint) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            out.write(message.bytes(), 0, message.bytes().length);
        }
        return EndpointTest.hex(out.toByteArray());
    }

    static String requestFrameHex() {
        return EndpointTest.hex(Frames.request(REQUEST_TYPE, STREAM, new byte[0]));
    }

    static void assertResult(final Endpoint endpoint, final int status, final Certainty certainty) {
        final List<Event> events = Drive.drainEvents(endpoint);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(Event.Kind.RESULT);
        assertThat(events.get(0).streamId()).isEqualTo(STREAM);
        assertThat(events.get(0).status()).isEqualTo(status);
        assertThat(events.get(0).certainty()).contains(certainty);
    }

    @Test
    void responseToNumberedOnlyRequestIsDiscardedAndRequestStillGoesOut() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final long ticket = server.request(REQUEST_TYPE, new byte[0]);

        Drive.receive(server, response());

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(server.openStreamCount()).isEqualTo(1);
        softly.assertThat(sent(server)).isEqualTo(requestFrameHex());
        softly.assertAll();
    }

    @Test
    void resetToNumberedOnlyRequestIsDiscardedAndRequestStillGoesOut() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.request(REQUEST_TYPE, new byte[0]);

        Drive.receive(server, reset(ErrorCode.REFUSED));

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(sent(server)).isEqualTo(requestFrameHex());
        softly.assertAll();
    }

    abstract boolean isEndpointResponseBeforeHandoffPart0();
}
