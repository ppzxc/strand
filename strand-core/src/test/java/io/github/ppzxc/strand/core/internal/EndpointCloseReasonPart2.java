package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointCloseReasonPart2 extends EndpointCloseReasonPart1 {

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

    @Override
    boolean isEndpointCloseReasonPart1() {
        return true;
    }

    abstract boolean isEndpointCloseReasonPart2();
}
