package io.github.ppzxc.strand.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class MultiClientDisconnectScenario {
    private static final int CLIENT_COUNT = 16;

    private MultiClientDisconnectScenario() {}

    static CompletableFuture<RequestResult> requestFor(final WirePeer client, final int index) {
        final WirePeer.SentRequest sent =
                client.request(Fixtures.APPLICATION_TYPE + index, Fixtures.payload("client-" + index));
        client.logResult(sent);
        return sent.result();
    }

    static RequestResult await(final CompletableFuture<RequestResult> future) {
        return Fixtures.await(future);
    }

    static void run(
            final Transport transport,
            final TcpServer server,
            final List<WirePeer> clients,
            final List<WirePeer> serverSides,
            final int aborted)
            throws InterruptedException {
        connectClients(transport, server, clients, serverSides);
        verifyInitialRequests(clients);
        final CloseNotice abortedNotice = disconnectOneAndVerifyOthers(clients, serverSides, aborted);
        closeConnections(clients, serverSides, aborted);
        assertConnectionClosures(clients, serverSides, aborted, abortedNotice);
    }

    private static void connectClients(
            final Transport transport,
            final TcpServer server,
            final List<WirePeer> clients,
            final List<WirePeer> serverSides)
            throws InterruptedException {
        for (int i = 0; i < CLIENT_COUNT; i++) {
            clients.add(WirePeer.connect(transport, server.port(), null));
            serverSides.add(server.awaitPeer());
        }
    }

    private static void verifyInitialRequests(final List<WirePeer> clients) {
        final List<CompletableFuture<RequestResult>> results = new ArrayList<>();
        for (int i = 0; i < CLIENT_COUNT; i++) {
            results.add(requestFor(clients.get(i), i));
        }
        for (int i = 0; i < CLIENT_COUNT; i++) {
            final RequestResult result = await(results.get(i));
            assertThat(result.status()).isEqualTo(i);
            assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        }
    }

    private static CloseNotice disconnectOneAndVerifyOthers(
            final List<WirePeer> clients, final List<WirePeer> serverSides, final int aborted)
            throws InterruptedException {
        final List<CompletableFuture<RequestResult>> results = new ArrayList<>();
        for (int i = 0; i < CLIENT_COUNT; i++) {
            if (i != aborted) {
                results.add(requestFor(clients.get(i), i));
            }
        }
        clients.get(aborted).stop();
        final CloseNotice abortedNotice = serverSides.get(aborted).awaitClosed();
        for (int i = 0; i < results.size(); i++) {
            final int client = i < aborted ? i : i + 1;
            assertThat(await(results.get(i)).status()).isEqualTo(client);
        }
        return abortedNotice;
    }

    private static void closeConnections(
            final List<WirePeer> clients, final List<WirePeer> serverSides, final int aborted)
            throws InterruptedException {
        for (int i = 0; i < CLIENT_COUNT; i++) {
            if (i != aborted) {
                clients.get(i).closeConnection();
                clients.get(i).awaitClosed();
            }
            serverSides.get(i).awaitClosed();
        }
        clients.forEach(peer -> {
            peer.awaitResultsLogged();
            peer.close();
        });
        serverSides.forEach(WirePeer::close);
    }

    private static void assertConnectionClosures(
            final List<WirePeer> clients,
            final List<WirePeer> serverSides,
            final int aborted,
            final CloseNotice abortedNotice) {
        assertThat(abortedNotice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(serverSides.get(aborted).closedNotices()).hasSize(1);
        assertThat(serverSides.get(aborted).drainRequests()).hasSize(1);
        assertThat(serverSides.get(aborted).log()).containsExactly(WirePeer.REQUEST_RECEIVED, WirePeer.CLOSED);
        for (int i = 0; i < CLIENT_COUNT; i++) {
            if (i != aborted) {
                assertSurvivingConnectionClosed(clients.get(i), serverSides.get(i), i);
            }
        }
    }

    private static void assertSurvivingConnectionClosed(
            final WirePeer client, final WirePeer serverSide, final int index) {
        assertThat(client.closedNotices()).as("클라이언트 %d의 종료 알림", index).hasSize(1);
        assertThat(client.closedNotices().get(0).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(serverSide.closedNotices()).as("서버 쪽 연결 %d의 종료 알림", index).hasSize(1);
        assertThat(serverSide.closedNotices().get(0).kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(serverSide.drainRequests()).as("서버 쪽 연결 %d의 받은 요청", index).hasSize(2);
        assertThat(client.log())
                .as("클라이언트 %d의 기록", index)
                .containsExactly(WirePeer.RESULT, WirePeer.RESULT, WirePeer.CLOSED);
        assertThat(serverSide.log())
                .as("서버 쪽 연결 %d의 기록", index)
                .containsExactly(WirePeer.REQUEST_RECEIVED, WirePeer.REQUEST_RECEIVED, WirePeer.CLOSED);
    }
}
