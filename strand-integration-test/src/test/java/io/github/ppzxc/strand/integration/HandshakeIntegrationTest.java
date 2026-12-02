package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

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
class HandshakeIntegrationTest {

    @TransportTest
    @DisplayName("TCP 연결을 열고 바로 낸 요청이 핸드셰이크 뒤 서버에 도달한다 (규격 3.1~3.3)")
    void requestSentBeforeHandshakeReachesServer(final Transport transport) throws InterruptedException {
        try (TcpServer server = TcpServer.start(transport);
                WirePeer client = WirePeer.connect(transport, server.port(), null)) {
            final WirePeer serverSide = server.awaitPeer();
            client.request(APPLICATION_TYPE, Fixtures.payload("hello"));

            final TransportWire.Incoming received =
                    WirePeerEvents.observe(serverSide).awaitRequest();

            assertThat(received.type()).isEqualTo(APPLICATION_TYPE);
            assertThat(received.payload()).isEqualTo(Fixtures.payload("hello"));
        }
    }
}
