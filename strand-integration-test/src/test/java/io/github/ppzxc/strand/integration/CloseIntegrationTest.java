package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static io.github.ppzxc.strand.integration.Fixtures.STATUS_OK;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;

@NullMarked
@SuppressWarnings("PMD.TestClassWithoutTestCases")
@PolicyException(
        rule = "PMD.TestClassWithoutTestCases",
        reason = "@TransportTest is a JUnit @ParameterizedTest composed annotation that PMD does not recognize.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class CloseIntegrationTest {

    @TransportTest
    @DisplayName("NO_ERROR CLOSE로 끝내면 양쪽이 종료 알림을 정확히 한 번씩 받는다 (규격 3.5)")
    void normalCloseNotifiesOncePerSide(final Transport transport) throws InterruptedException {
        try (TcpServer server = TcpServer.start(transport, type -> STATUS_OK);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            final WirePeer serverSide = server.awaitPeer();
            Fixtures.await(
                    client.request(APPLICATION_TYPE, Fixtures.payload("hello")).result());

            client.closeConnection();
            final CloseNotice atClient = WirePeerEvents.observe(client).awaitClosed();
            final CloseNotice atServer = WirePeerEvents.observe(serverSide).awaitClosed();
            client.stop();
            serverSide.stop();

            assertThat(WirePeerEvents.observe(client).closedNotices()).hasSize(1);
            assertThat(WirePeerEvents.observe(serverSide).closedNotices()).hasSize(1);
            assertThat(atClient.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            assertThat(atClient.sender()).contains(CloseNotice.Sender.LOCAL);
            assertThat(atServer.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            assertThat(atServer.sender()).contains(CloseNotice.Sender.PEER);
        }
    }
}
