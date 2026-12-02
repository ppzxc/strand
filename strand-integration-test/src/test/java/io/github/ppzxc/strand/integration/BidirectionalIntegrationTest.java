package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;

@NullMarked
@ExtendWith(PassageObservation.class)
@SuppressWarnings("PMD.TestClassWithoutTestCases")
@PolicyException(
        rule = "PMD.TestClassWithoutTestCases",
        reason = "@TransportTest is a JUnit @ParameterizedTest composed annotation that PMD does not recognize.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class BidirectionalIntegrationTest {

    private static final int REQUESTS_PER_SIDE = 3;

    private static final int CLIENT_OFFSET = REQUESTS_PER_SIDE;

    private static RequestResult await(final CompletableFuture<RequestResult> future) {
        return Fixtures.await(future);
    }

    @TransportTest
    @DisplayName("서버와 클라이언트가 번갈아 요청을 내도 홀수·짝수 stream_id가 섞이지 않는다 (규격 4.2)")
    void bothSidesRequestWithoutMixingStreamNumbers(final Transport transport) throws InterruptedException {
        try (TcpServer server = TcpServer.start(transport, type -> type - APPLICATION_TYPE);
                WirePeer client =
                        WirePeer.connect(transport, server.port(), type -> type - APPLICATION_TYPE + CLIENT_OFFSET)) {
            final WirePeer serverSide = server.awaitPeer();
            final List<CompletableFuture<RequestResult>> fromClient = new ArrayList<>();
            final List<CompletableFuture<RequestResult>> fromServer = new ArrayList<>();
            for (int i = 0; i < REQUESTS_PER_SIDE; i++) {
                fromClient.add(client.request(APPLICATION_TYPE + i, Fixtures.payload("from-client-" + i))
                        .result());
                fromServer.add(serverSide
                        .request(APPLICATION_TYPE + i, Fixtures.payload("from-server-" + i))
                        .result());
            }

            for (int i = 0; i < REQUESTS_PER_SIDE; i++) {
                final RequestResult clientResult = await(fromClient.get(i));
                final RequestResult serverResult = await(fromServer.get(i));
                assertThat(clientResult.certainty()).isEqualTo(Certainty.RESPONSE);
                assertThat(serverResult.certainty()).isEqualTo(Certainty.RESPONSE);
                assertThat(clientResult.status()).isEqualTo(i);
                assertThat(serverResult.status()).isEqualTo(i + CLIENT_OFFSET);
            }

            if (!transport.observesPassage()) {
                return;
            }

            for (int i = 0; i < REQUESTS_PER_SIDE; i++) {
                WirePeerEvents.observe(serverSide).awaitRequest();
                WirePeerEvents.observe(client).awaitRequest();
            }
            final Map<Long, Integer> serverTypes =
                    Fixtures.requestTypeByStream(serverSide.passage().readFrames(), true);
            final Map<Long, Integer> clientTypes =
                    Fixtures.requestTypeByStream(client.passage().readFrames(), false);

            assertThat(serverTypes)
                    .containsOnly(
                            entry(1L, APPLICATION_TYPE),
                            entry(3L, APPLICATION_TYPE + 1),
                            entry(5L, APPLICATION_TYPE + 2));
            assertThat(clientTypes)
                    .containsOnly(
                            entry(2L, APPLICATION_TYPE),
                            entry(4L, APPLICATION_TYPE + 1),
                            entry(6L, APPLICATION_TYPE + 2));
        }
    }
}
