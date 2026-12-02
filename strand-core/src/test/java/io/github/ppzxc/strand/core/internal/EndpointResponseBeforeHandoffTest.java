package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointResponseBeforeHandoffTest extends EndpointResponseBeforeHandoffPart0 {
    @Override
    boolean isEndpointResponseBeforeHandoffPart0() {
        return true;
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
