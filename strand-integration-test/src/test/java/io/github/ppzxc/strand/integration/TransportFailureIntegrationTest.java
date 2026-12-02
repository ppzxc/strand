package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static io.github.ppzxc.strand.integration.Fixtures.STATUS_OK;
import static io.github.ppzxc.strand.integration.Fixtures.UNAVAILABLE;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@NullMarked
@ExtendWith(PassageObservation.class)
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Failure assertions read ControlledPassage from nio.internal to see unwritten frames.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class TransportFailureIntegrationTest {

    private static final String HELLO_PAYLOAD = "hello";

    private static RequestResult await(final WirePeer.SentRequest sent) {
        return Fixtures.await(sent.result());
    }

    @TransportTest
    @DisplayName("CLOSE 없이 TCP가 끊기면 대기 요청이 UNAVAILABLE로 끝나고 종료 알림이 한 번 온다 (규격 3.5)")
    void abruptDisconnectFailsPendingRequestOnce(final Transport transport) throws InterruptedException {
        try (TcpServer server = TcpServer.start(transport);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            final WirePeer serverSide = server.awaitPeer();
            final WirePeer.SentRequest handle = client.request(APPLICATION_TYPE, Fixtures.payload(HELLO_PAYLOAD));
            WirePeerEvents.observe(client).logResult(handle);
            WirePeerEvents.observe(serverSide).awaitRequest();

            serverSide.stop();
            final RequestResult result = await(handle);
            final CloseNotice closed = WirePeerEvents.observe(client).awaitClosed();
            WirePeerEvents.observe(client).awaitResultsLogged();
            client.stop();

            assertSoftly(softly -> {
                softly.assertThat(result.status()).isEqualTo(UNAVAILABLE);
                softly.assertThat(result.certainty()).isEqualTo(Certainty.UNKNOWN);
                softly.assertThat(closed.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
                softly.assertThat(closed.cause()).isPresent();
                softly.assertThat(WirePeerEvents.observe(client).closedNotices())
                        .hasSize(1);
                softly.assertThat(WirePeerEvents.observe(client).log())
                        .containsExactly(WirePeer.RESULT, WirePeer.CLOSED);
            });
        }
    }

    @Test
    @DisplayName("[nio 전용] 프레임을 보내지 못한 요청은 연결이 끝날 때 처리 안 됨으로 끝난다 (규격 3.5)")
    void requestNeverWrittenEndsAsNotProcessed() throws InterruptedException {
        final Transport transport = Transport.NIO;
        try (TcpServer server = TcpServer.start(transport);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            final WirePeer serverSide = server.awaitPeer();
            final ControlledPassage passage = client.passage();

            passage.writeCapacity(0);
            final int framesBefore = passage.writtenFrames().size();
            final WirePeer.SentRequest handle = client.request(APPLICATION_TYPE, Fixtures.payload(HELLO_PAYLOAD));
            WirePeerEvents.observe(client).logResult(handle);

            serverSide.stop();
            final RequestResult result = await(handle);
            WirePeerEvents.observe(client).awaitClosed();

            WirePeerEvents.observe(client).awaitResultsLogged();
            client.stop();

            assertSoftly(softly -> {
                softly.assertThat(result.status()).isEqualTo(UNAVAILABLE);
                softly.assertThat(result.certainty()).isEqualTo(Certainty.NOT_PROCESSED);
                softly.assertThat(WirePeerEvents.observe(client).closedNotices())
                        .hasSize(1);
                softly.assertThat(WirePeerEvents.observe(client).log())
                        .containsExactlyInAnyOrder(WirePeer.RESULT, WirePeer.CLOSED);
                softly.assertThat(passage.writtenFrames()).hasSize(framesBefore);
            });
        }
    }

    @Test
    @DisplayName("[nio 전용] 1바이트씩 읽어도 프레임이 조립되어 요청과 응답이 오간다 (규격 2.1)")
    void framesAreReassembledFromOneByteReads() throws InterruptedException {
        final Transport transport = Transport.NIO;
        PassageObservation.splitReads(1);
        try (TcpServer server = TcpServer.start(transport, type -> STATUS_OK);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            final WirePeer serverSide = server.awaitPeer();

            final RequestResult result = await(client.request(APPLICATION_TYPE, Fixtures.payload(HELLO_PAYLOAD)));
            final TransportWire.Incoming received =
                    WirePeerEvents.observe(serverSide).awaitRequest();
            final int receivedType = received.type();
            final byte[] requestPayload = received.payload();
            final int responseStatus = result.status();
            final byte[] responsePayload = result.payload();

            WirePeerEvents.observe(serverSide)
                    .awaitReceivedBytes(client.passage().writtenBytes());
            WirePeerEvents.observe(client)
                    .awaitReceivedBytes(serverSide.passage().writtenBytes());
            assertSoftly(softly -> {
                softly.assertThat(receivedType).isEqualTo(APPLICATION_TYPE);
                softly.assertThat(requestPayload).isEqualTo(Fixtures.payload(HELLO_PAYLOAD));
                softly.assertThat(responseStatus).isEqualTo(STATUS_OK);
                softly.assertThat(responsePayload).isEqualTo(Fixtures.payload("ok"));
            });
        }
    }
}
