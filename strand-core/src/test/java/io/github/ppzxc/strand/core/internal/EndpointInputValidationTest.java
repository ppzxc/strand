package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointInputValidationTest {

    private static final int REQUEST_TYPE = 257;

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

    @Test
    void closeAcceptsEveryErrorCodeThatCloseMayCarry() {
        final int[] allowed = {
            ErrorCode.NO_ERROR,
            ErrorCode.PROTOCOL_ERROR,
            ErrorCode.INTERNAL_ERROR,
            ErrorCode.EXCESSIVE_USE,
            ErrorCode.UNRESPONSIVE,
            ErrorCode.UNAUTHENTICATED
        };
        for (final int code : allowed) {
            final Endpoint server = openServer();

            server.close(code);

            assertThat(Drive.drainMessages(server)).as("code %d", code).hasSize(1);
        }
    }

    @Test
    void closeRejectsErrorCodesThatCloseMayNotCarryAndChangesNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final int[] rejected = {ErrorCode.REFUSED, ErrorCode.CANCEL, 8, 255, -1, Integer.MAX_VALUE};
        for (final int code : rejected) {
            final Endpoint server = openServer();

            softly.assertThatThrownBy(() -> server.close(code)).isInstanceOf(IllegalArgumentException.class);
            softly.assertThatThrownBy(() -> server.close(code, "reason")).isInstanceOf(IllegalArgumentException.class);
            softly.assertThat(Drive.drainMessages(server)).as("code %d", code).isEmpty();
            softly.assertThat(Drive.drainEvents(server)).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void respondAcceptsStatusZeroThroughSixteenOnly() {
        final SoftAssertions softly = new SoftAssertions();
        for (final int status : new int[] {0, 16}) {
            final Endpoint server = openServer();
            Drive.receive(server, Frames.request(REQUEST_TYPE, 1, emptyBody()));
            Drive.drainEvents(server);

            softly.assertThat(server.respond(1, status, emptyBody()))
                    .as("status %d", status)
                    .isTrue();
        }
        for (final int status : new int[] {17, 255, 256, -1}) {
            final Endpoint server = openServer();
            Drive.receive(server, Frames.request(REQUEST_TYPE, 1, emptyBody()));
            Drive.drainEvents(server);
            Drive.drainMessages(server);

            softly.assertThatThrownBy(() -> server.respond(1, status, emptyBody()))
                    .isInstanceOf(IllegalArgumentException.class);
            softly.assertThat(Drive.drainMessages(server))
                    .as("status %d", status)
                    .isEmpty();

            softly.assertThat(server.respond(1, 0, emptyBody())).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void peerCloseWithReservedErrorCodeIsReportedAsInternalError() {
        final SoftAssertions softly = new SoftAssertions();

        for (final int code : new int[] {8, 255, -1}) {
            final Endpoint server = openServer();

            Drive.receive(server, Frames.close(code, 0));

            final List<Event> events = Drive.drainEvents(server);
            final CloseReason reason =
                    events.get(events.size() - 1).closeReason().orElseThrow(AssertionError::new);
            softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
            softly.assertThat(reason.errorCode()).as("code %d", code).isEqualTo(ErrorCode.INTERNAL_ERROR);
            softly.assertThat(reason.sender()).contains(CloseReason.Sender.PEER);
        }
        softly.assertAll();
    }

    private static byte[] emptyBody() {
        return new byte[0];
    }
}
