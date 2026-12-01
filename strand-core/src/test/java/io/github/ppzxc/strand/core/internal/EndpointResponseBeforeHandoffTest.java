package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointResponseBeforeHandoffTest {

    private static final int REQUEST_TYPE = 257;
    private static final long STREAM = 2;

    private static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainEvents(server);
        Drive.drainMessages(server);
        return server;
    }

    private static byte[] response() {
        return Frames.response(REQUEST_TYPE, STREAM, 0);
    }

    private static byte[] reset(final int errorCode) {
        return Frames.reset(STREAM, errorCode);
    }

    private static String sent(final Endpoint endpoint) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            out.write(message.bytes(), 0, message.bytes().length);
        }
        return EndpointTest.hex(out.toByteArray());
    }

    private static String requestFrameHex() {
        return EndpointTest.hex(Frames.request(REQUEST_TYPE, STREAM, new byte[0]));
    }

    private static void assertResult(final Endpoint endpoint, final int status, final Certainty certainty) {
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

    @Test
    void responseAndResetToRequestBeingWrittenAreDiscardedAndWritingContinues() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final long ticket = server.request(REQUEST_TYPE, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        softly.assertThat(server.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);

        Drive.receive(server, response());
        Drive.receive(server, reset(ErrorCode.CANCEL));

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.openStreamCount()).isEqualTo(1);
        final EndpointOutput rest = Drive.nextOutput(server);
        softly.assertThat(rest.id()).isEqualTo(request.id());
        server.outputProgress(rest.id(), rest.length() - 1);
        softly.assertAll();
    }

    @Test
    void responseToHandedOffRequestIsResult() {
        final Endpoint server = openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, response());

        assertResult(server, 0, Certainty.RESPONSE);
    }

    @Test
    void resetToHandedOffRequestIsUnknownResult() {
        final Endpoint server = openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        Drive.drainMessages(server);

        Drive.receive(server, reset(ErrorCode.CANCEL));

        assertResult(server, Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void connectionErrorCheckStillComesFirst() {
        final Endpoint server = openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        final byte[] bad = Arrays.copyOf(reset(ErrorCode.CANCEL), Frames.reset(STREAM, 0).length + 1);
        bad[3] = (byte) (bad[3] + 1);

        Drive.receive(server, bad);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).contains(Event.Kind.CLOSED);
    }

    @Test
    void drainingConnectionStaysOpenWhileUnhandedRequestRemains() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.receive(server, response());

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.openStreamCount()).isEqualTo(1);

        Drive.drainMessages(server);
        Drive.receive(server, response());
        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }
}
