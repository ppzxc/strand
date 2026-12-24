package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.AUTH_ANONYMOUS;
import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.HELLO;
import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.HELLO_ACK;
import static io.github.ppzxc.strand.core.internal.EndpointCloseReasonFixture.PREFACE;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCloseReasonTest {

    static final String BAD_FRAME = "0000000f0004" + "00000000000000000000000000";

    @Test
    void localNoErrorCloseEndsAsCloseSentByMe() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        server.close(ErrorCode.NO_ERROR);

        final CloseReason reason = EndpointCloseReasonFixture.closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.NO_ERROR);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.LOCAL);
        softly.assertAll();
    }

    @Test
    void peerNoErrorCloseEndsAsCloseSentByThePeer() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));

        final CloseReason reason = EndpointCloseReasonFixture.closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void closeAfterStreamsDrainKeepsTheSenderOfTheFirstClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = EndpointCloseReasonFixture.openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        client.abortClosing();

        final CloseReason reason = EndpointCloseReasonFixture.closedReason(client);

        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.CLOSE);
        softly.assertThat(reason.sender()).contains(CloseReason.Sender.LOCAL);
        softly.assertAll();
    }

    @Test
    void localErrorCloseCarriesItsErrorCode() {
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        server.close(ErrorCode.UNRESPONSIVE);

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(server), ErrorCode.UNRESPONSIVE, CloseReason.Sender.LOCAL);
    }

    @Test
    void peerErrorCloseCarriesItsErrorCode() {
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        Drive.receive(server, Frames.close(ErrorCode.EXCESSIVE_USE, 0));

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(server), ErrorCode.EXCESSIVE_USE, CloseReason.Sender.PEER);
    }

    @Test
    void peerErrorCloseDuringClosingReplacesTheNormalClose() {
        final Endpoint client = EndpointCloseReasonFixture.openClient();
        client.request(257, new byte[0]);
        client.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(client);

        Drive.receive(client, Frames.close(ErrorCode.INTERNAL_ERROR, 0));

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(client), ErrorCode.INTERNAL_ERROR, CloseReason.Sender.PEER);
    }

    @Test
    void connectionErrorEndsAsProtocolErrorCloseSentByMe() {
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        Drive.receive(server, EndpointCloseReasonFixture.bytes(BAD_FRAME));

        EndpointCloseReasonFixture.assertErrorClose(
                EndpointCloseReasonFixture.closedReason(server), ErrorCode.PROTOCOL_ERROR, CloseReason.Sender.LOCAL);
    }

    @Test
    void connectionErrorWithoutAnySentCloseStillReportsAnErrorClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults());

        Drive.receive(server, EndpointCloseReasonFixture.bytes("0000000000000000"));

        final CloseReason reason = EndpointCloseReasonFixture.closedReason(server);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertAll();
    }

    @Test
    void authenticatorRejectionEndsAsErrorCloseWithoutALocalCause() {
        final Endpoint server = Drive.server(EndpointConfig.defaults(), (m, c) -> AuthDecision.REJECT);
        Drive.receive(server, EndpointCloseReasonFixture.bytes(PREFACE));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(HELLO_ACK));
        Drive.receive(server, EndpointCloseReasonFixture.bytes(AUTH_ANONYMOUS));

        final Event closed = EndpointCloseReasonFixture.closedEvent(server);

        EndpointCloseReasonFixture.assertErrorClose(
                closed.closeReason().get(), ErrorCode.UNAUTHENTICATED, CloseReason.Sender.LOCAL);
    }
}
