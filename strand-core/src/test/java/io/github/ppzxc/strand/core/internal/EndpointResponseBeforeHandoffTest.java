package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointResponseHandoffFixture.REQUEST_TYPE;
import static io.github.ppzxc.strand.core.internal.EndpointResponseHandoffFixture.STREAM;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointResponseBeforeHandoffTest {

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

    @Test
    void responseToNumberedOnlyRequestIsDiscardedAndRequestStillGoesOut() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        final long ticket = server.request(REQUEST_TYPE, new byte[0]);

        Drive.receive(server, EndpointResponseHandoffFixture.response());

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.NUMBERED_UNWRITTEN);
        softly.assertThat(server.openStreamCount()).isEqualTo(1);
        softly.assertThat(sent(server)).isEqualTo(requestFrameHex());
        softly.assertAll();
    }

    @Test
    void resetToNumberedOnlyRequestIsDiscardedAndRequestStillGoesOut() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        server.request(REQUEST_TYPE, new byte[0]);

        Drive.receive(server, EndpointResponseHandoffFixture.reset(ErrorCode.REFUSED));

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(sent(server)).isEqualTo(requestFrameHex());
        softly.assertAll();
    }

    @Test
    void responseAndResetToRequestBeingWrittenAreDiscardedAndWritingContinues() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        final long ticket = server.request(REQUEST_TYPE, new byte[0]);
        final EndpointOutput request = Drive.nextOutput(server);
        server.outputProgress(request.id(), 1);
        softly.assertThat(server.requestState(ticket)).isEqualTo(OwnRequestLedger.RequestState.WRITING_STARTED);

        Drive.receive(server, EndpointResponseHandoffFixture.response());
        Drive.receive(server, EndpointResponseHandoffFixture.reset(ErrorCode.CANCEL));

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.openStreamCount()).isEqualTo(1);
        final EndpointOutput rest = Drive.nextOutput(server);
        softly.assertThat(rest.id()).isEqualTo(request.id());
        server.outputProgress(rest.id(), rest.length() - 1);
        softly.assertAll();
    }

    @Test
    void connectionErrorCheckStillComesFirst() {
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        final byte[] bad = Arrays.copyOf(
                EndpointResponseHandoffFixture.reset(ErrorCode.CANCEL), Frames.reset(STREAM, 0).length + 1);
        bad[3] = (byte) (bad[3] + 1);

        Drive.receive(server, bad);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).contains(Event.Kind.CLOSED);
    }

    @Test
    void drainingConnectionStaysOpenWhileUnhandedRequestRemains() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointResponseHandoffFixture.openServer();
        server.request(REQUEST_TYPE, new byte[0]);
        server.close(ErrorCode.NO_ERROR);
        Drive.receive(server, EndpointResponseHandoffFixture.response());

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertThat(server.openStreamCount()).isEqualTo(1);

        Drive.drainMessages(server);
        Drive.receive(server, EndpointResponseHandoffFixture.response());
        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }
}
