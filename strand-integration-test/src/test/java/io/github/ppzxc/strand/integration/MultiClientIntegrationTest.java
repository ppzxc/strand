package io.github.ppzxc.strand.integration;

import static io.github.ppzxc.strand.integration.Fixtures.APPLICATION_TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;

@NullMarked
@ExtendWith(PassageObservation.class)
@SuppressWarnings({"PMD.TestClassWithoutTestCases", "PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.TestClassWithoutTestCases",
        reason = "@TransportTest is a JUnit @ParameterizedTest composed annotation that PMD does not recognize.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Multi-client assertions read ControlledPassage frames from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class MultiClientIntegrationTest {

    private static final int CLIENT_COUNT = 16;

    private static final long FIRST_CLIENT_ID = 1L;

    private static TcpServer startServer(final Transport transport) {
        return TcpServer.start(transport, type -> type - APPLICATION_TYPE);
    }

    @TransportTest
    @DisplayName("클라이언트 16개가 동시에 연결해도 응답이 자기 연결로만 돌아온다 (규격 4.2)")
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The local stream index is built after all concurrent requests have completed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void concurrentClientsEachGetTheirOwnResponse(final Transport transport) throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(CLIENT_COUNT);
        try (TcpServer server = startServer(transport)) {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<RequestResult>> results = new ArrayList<>();
            for (int i = 0; i < CLIENT_COUNT; i++) {
                final int index = i;
                results.add(pool.submit(() -> connectAndRequest(transport, server.port(), index, start)));
            }
            start.countDown();

            for (int i = 0; i < CLIENT_COUNT; i++) {
                final RequestResult result = Fixtures.await(results.get(i));
                assertThat(result.certainty()).as("클라이언트 %d의 결과 확정성", i).isEqualTo(Certainty.RESPONSE);
                assertThat(result.status()).as("클라이언트 %d의 status", i).isEqualTo(i);
            }

            if (!transport.observesPassage()) {
                return;
            }

            final Map<Integer, Long> streamByType = new HashMap<>();
            for (int i = 0; i < CLIENT_COUNT; i++) {
                final WirePeer serverSide = server.awaitPeer();
                WirePeerEvents.observe(serverSide).awaitRequest();
                for (final ControlledPassage.Frame frame : serverSide.passage().readFrames()) {
                    if (frame.type() >= APPLICATION_TYPE) {
                        streamByType.put(frame.type(), frame.streamId());
                    }
                }
            }
            assertThat(streamByType)
                    .hasSize(CLIENT_COUNT)
                    .allSatisfy((type, streamId) -> assertThat(streamId).isEqualTo(FIRST_CLIENT_ID));
        } finally {
            pool.shutdownNow();
        }
    }

    private static RequestResult connectAndRequest(
            final Transport transport, final int port, final int index, final CountDownLatch start)
            throws InterruptedException {
        start.await();
        try (WirePeer client = WirePeer.connect(transport, port, null)) {
            return MultiClientDisconnectScenario.await(MultiClientDisconnectScenario.requestFor(client, index));
        }
    }

    @TransportTest
    @DisplayName("수립된 연결 하나가 비정상 종료돼도 나머지 연결은 영향을 받지 않는다 (규격 3.5, 4.2)")
    void oneAbruptDisconnectDoesNotAffectOthers(final Transport transport) throws InterruptedException {
        final int aborted = 0;
        final List<WirePeer> clients = new ArrayList<>();
        final List<WirePeer> serverSides = new ArrayList<>();
        try (TcpServer server = startServer(transport)) {
            MultiClientDisconnectScenario.run(transport, server, clients, serverSides, aborted);
        } finally {
            clients.forEach(WirePeer::close);
        }
    }
}
