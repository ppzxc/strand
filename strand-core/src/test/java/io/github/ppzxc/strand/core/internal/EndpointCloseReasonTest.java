package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointCloseReasonTest {

    private static final String HELLO = "0000001000010000000000000000000000000000";
    private static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    private static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    private static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    private static final String PREFACE = "c0de535452300000";
    private static final String BAD_FRAME = "0000000f0004" + "00000000000000000000000000";

    private static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    private static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static Endpoint openClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        return client;
    }

    private static Event closedEvent(final Endpoint endpoint) {
        final List<Event> events = Drive.drainEvents(endpoint);
        final Event closed = events.get(events.size() - 1);
        assertThat(closed.kind()).isEqualTo(Event.Kind.CLOSED);
        return closed;
    }

    private static CloseReason closedReason(final Endpoint endpoint) {
        return closedEvent(endpoint).closeReason().orElseThrow(AssertionError::new);
    }

    @Test
    void applicationCanAttachUtf8ReasonToClose() {
        final Endpoint server = openServer();

        server.close(ErrorCode.NO_ERROR, "hi");

        assertThat(EndpointTest.hex(Drive.drainMessages(server).get(0).bytes()))
                .isEqualTo("0000001e000300000000000000000000000000000000000000000000000000006869");
    }

    @Test
    void closeRejectsANullReasonBeforeChangingConnectionState() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();

        softly.assertThatThrownBy(() -> server.close(ErrorCode.NO_ERROR, null))
                .isInstanceOf(NullPointerException.class);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void closeRejectsANullReasonEvenAfterClosingStarted() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.close(ErrorCode.NO_ERROR, "first");
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        softly.assertThatThrownBy(() -> server.close(ErrorCode.NO_ERROR, null))
                .isInstanceOf(NullPointerException.class);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void closeReasonIsTruncatedAtTheFrameLimitOnAValidUtf8Boundary() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final StringBuilder reason = new StringBuilder();
        for (int i = 0; i < 21_836; i++) {
            reason.append('가');
        }

        server.close(ErrorCode.NO_ERROR, reason.toString());

        final byte[] frame = Drive.drainMessages(server).get(0).bytes();
        softly.assertThat(frame).hasSize(65_534);
        softly.assertThat(EndpointTest.hex(Arrays.copyOfRange(frame, frame.length - 3, frame.length)))
                .isEqualTo("eab080");
        softly.assertAll();
    }

    @Test
    void closeReasonPreservesValuesBelowAndExactlyAtTheNegotiatedLimit() {
        for (final int reasonBytes : new int[] {65_503, 65_504}) {
            final Endpoint server = openServer();
            final StringBuilder reason = new StringBuilder();
            for (int i = 0; i < reasonBytes; i++) {
                reason.append('a');
            }

            server.close(ErrorCode.NO_ERROR, reason.toString());

            assertThat(Drive.drainMessages(server).get(0).bytes()).hasSize(32 + reasonBytes);
        }
    }

    @Test
    void closeBeforePeerHelloUsesTheSixteenKiBFrameLimit() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, bytes(PREFACE));
        Drive.drainMessages(server);
        final StringBuilder reason = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            reason.append('x');
        }

        server.close(ErrorCode.NO_ERROR, reason.toString());

        assertThat(Drive.drainMessages(server).get(0).bytes()).hasSize(16_384);
    }

    private static void assertErrorClose(
            final CloseReason reason, final int errorCode, final CloseReason.Sender sender) {
        assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        assertThat(reason.errorCode()).isEqualTo(errorCode);
        assertThat(reason.sender()).contains(sender);
    }

    @Test
    void localNoErrorCloseEndsAsCloseSentByMe() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();

        server.close(ErrorCode.NO_ERROR);

        final CloseReason reason = closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.NO_ERROR);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.LOCAL);
        softly.assertAll();
    }

    @Test
    void peerNoErrorCloseEndsAsCloseSentByThePeer() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();

        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));

        final CloseReason reason = closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void closeAfterStreamsDrainKeepsTheSenderOfTheFirstClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        client.abortClosing();

        final CloseReason reason = closedReason(client);

        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.LOCAL);
        softly.assertAll();
    }

    @Test
    void localErrorCloseCarriesItsErrorCode() {
        final Endpoint server = openServer();

        server.close(ErrorCode.UNRESPONSIVE);

        assertErrorClose(closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void peerErrorCloseCarriesItsErrorCode() {
        final Endpoint server = openServer();

        Drive.receive(server, Frames.close(ErrorCode.EXCESSIVE_USE, 0));

        assertErrorClose(closedReason(server), ErrorCode.EXCESSIVE_USE, CloseReason.Sender.PEER);
    }

    @Test
    void peerErrorCloseDuringClosingReplacesTheNormalClose() {
        final Endpoint client = openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        Drive.receive(client, Frames.close(ErrorCode.INTERNAL_ERROR, 0));

        assertErrorClose(closedReason(client), ErrorCode.INTERNAL_ERROR, CloseReason.Sender.PEER);
    }

    @Test
    void connectionErrorEndsAsProtocolErrorCloseSentByMe() {
        final Endpoint server = openServer();

        Drive.receive(server, bytes(BAD_FRAME));

        assertErrorClose(closedReason(server), ErrorCode.PROTOCOL_ERROR, CloseReason.Sender.LOCAL);
    }

    @Test
    void connectionErrorWithoutAnySentCloseStillReportsAnErrorClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults());

        Drive.receive(server, bytes("0000000000000000"));

        final CloseReason reason = closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertAll();
    }

    @Test
    void authenticatorRejectionEndsAsErrorCloseWithoutALocalCause() {
        final Endpoint server = Drive.server(EndpointConfig.defaults(), (m, c) -> AuthDecision.REJECT);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));

        final Event closed = closedEvent(server);

        assertErrorClose(closed.closeReason().get(), ErrorCode.UNAUTHENTICATED, CloseReason.Sender.LOCAL);
    }

    @Test
    void disconnectWithoutCloseEndsAsDisconnected() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();

        server.disconnect();

        final CloseReason reason = closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
        softly.assertThat(reason.sender()).isEmpty();
        softly.assertAll();
    }

    @Test
    void disconnectBeforeTheAuthGateEndsAsDisconnected() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));

        client.disconnect();

        assertThat(closedReason(client).kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
    }

    @Test
    void disconnectWhileClosingEndsAsDisconnected() {
        final Endpoint client = openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        client.disconnect();

        assertThat(closedReason(client).kind()).isEqualTo(CloseReason.Kind.DISCONNECTED);
    }

    @Test
    void ackTimeoutWhileClosingReportsTheActualErrorCodeSentByMe() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        server.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        assertErrorClose(closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void ackTimeoutAfterThePeerClosedReportsTheActualErrorCode() {
        final EndpointConfig config =
                EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.advance(server, 600);
        Drive.drainMessages(server);
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));
        Drive.drainEvents(server);

        Drive.advance(server, 1500);

        assertErrorClose(closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void otherEventsCarryNoCloseReason() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));

        for (final Event event : Drive.drainEvents(client)) {
            assertThat(event.closeReason()).isEmpty();
        }
    }
}
