package io.github.ppzxc.strand.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@NullMarked
@ExtendWith(PassageObservation.class)
class CloseRaceIntegrationTest {

    private static final int REPEATS = 20;

    private static final long FINISH_MARGIN_MS = 2_000;

    private static RequestResult await(final CompletableFuture<RequestResult> future) {
        return Fixtures.await(future);
    }

    @Test
    @DisplayName("[nio 전용] 대기 요청이 있는 채 NO_ERROR CLOSE를 보내도 응답을 받은 뒤에 닫힌다 (규격 3.5)")
    void noErrorCloseWaitsForPendingResponse() throws InterruptedException {
        final Transport transport = Transport.NIO;
        try (TcpServer server = TcpServer.start(transport);
                Peer client = Peer.connect(transport, server.port(), null)) {
            final Peer serverSide = server.awaitPeer();
            final Peer.Sent sent = client.request(Fixtures.APPLICATION_TYPE, Fixtures.payload("hello"));
            final CompletableFuture<RequestResult> result = sent.result();
            final Wire.Incoming received = serverSide.awaitRequest();
            final long bytesBeforeClose = serverSide.passage().readBytes();

            client.closeConnection();
            serverSide.awaitReceivedBytes(bytesBeforeClose + Fixtures.CLOSE_FRAME_BYTES);
            assertThat(result).isNotDone();
            Fixtures.await(received.respond(Fixtures.STATUS_OK, Fixtures.payload("late")));
            final CloseNotice atClient = client.awaitClosed();
            final CloseNotice atServer = serverSide.awaitClosed();

            assertThat(sent.isResultRetained()).isTrue();
            assertThat(await(result).status()).isEqualTo(Fixtures.STATUS_OK);
            assertThat(await(result).certainty()).isEqualTo(Certainty.RESPONSE);
            assertThat(atClient.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            assertThat(atServer.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        }
    }

    @Test
    @DisplayName("[nio 전용] 대기 스트림이 있는 양쪽이 서로의 CLOSE를 보기 전에 CLOSE를 보내도 CLOSE는 각자 하나뿐이다 (규격 3.5)")
    void crossedCloseWhileClosingSendsOneCloseEach() throws InterruptedException {
        final Transport transport = Transport.NIO;
        try (TcpServer server = TcpServer.start(transport)) {
            try (Peer client = Peer.connect(transport, server.port(), null)) {
                final Peer serverSide = server.awaitPeer();
                final ControlledPassage clientPassage = client.passage();
                final ControlledPassage serverPassage = serverSide.passage();
                final CompletableFuture<RequestResult> fromClient = client.request(
                                Fixtures.APPLICATION_TYPE, Fixtures.payload("from-client"))
                        .result();
                final CompletableFuture<RequestResult> fromServer = serverSide
                        .request(Fixtures.APPLICATION_TYPE, Fixtures.payload("from-server"))
                        .result();
                final Wire.Incoming requestAtServer = serverSide.awaitRequest();
                final Wire.Incoming requestAtClient = client.awaitRequest();
                final long clientFrameCount = clientPassage.writtenFrames().size();
                final long serverFrameCount = serverPassage.writtenFrames().size();
                final long clientReadBytes = clientPassage.readBytes();
                final long serverReadBytes = serverPassage.readBytes();

                clientPassage.deferWrites();
                serverPassage.deferWrites();
                client.closeConnection();
                serverSide.closeConnection();
                Peer.awaitUntil(
                        () -> clientPassage.writtenFrames().size() > clientFrameCount
                                && serverPassage.writtenFrames().size() > serverFrameCount,
                        "양쪽이 CLOSE를 쓰지 않았다");
                clientPassage.releaseWrites();
                serverPassage.releaseWrites();
                client.awaitReceivedBytes(clientReadBytes + Fixtures.CLOSE_FRAME_BYTES);
                serverSide.awaitReceivedBytes(serverReadBytes + Fixtures.CLOSE_FRAME_BYTES);

                Fixtures.await(requestAtServer.respond(Fixtures.STATUS_OK, Fixtures.payload("ok")));
                Fixtures.await(requestAtClient.respond(Fixtures.STATUS_OK, Fixtures.payload("ok")));
                client.awaitClosed();
                serverSide.awaitClosed();
                client.stop();
                serverSide.stop();

                assertThat(await(fromClient).certainty()).isEqualTo(Certainty.RESPONSE);
                assertThat(await(fromServer).certainty()).isEqualTo(Certainty.RESPONSE);
                assertThat(Collections.frequency(clientPassage.writtenFrameTypes(), Fixtures.CLOSE_TYPE))
                        .isEqualTo(1);
                assertThat(Collections.frequency(serverPassage.writtenFrameTypes(), Fixtures.CLOSE_TYPE))
                        .isEqualTo(1);
                assertThat(client.closedNotices()).hasSize(1);
                assertThat(serverSide.closedNotices()).hasSize(1);
            }
        }
    }

    @TransportTest
    @DisplayName("양쪽이 동시에 CLOSE를 보내도 종료 알림은 양쪽에서 한 번씩만 온다 (규격 3.5)")
    void simultaneousCloseNotifiesOncePerSide(final Transport transport) throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try (TcpServer server = TcpServer.start(transport, type -> Fixtures.STATUS_OK)) {
            for (int round = 0; round < REPEATS; round++) {
                try (Peer client = Peer.connect(transport, server.port(), null)) {
                    final Peer serverSide = server.awaitPeer();
                    await(client.request(Fixtures.APPLICATION_TYPE, Fixtures.payload("hello"))
                            .result());

                    final CountDownLatch start = new CountDownLatch(1);
                    final long startedAt = System.nanoTime();
                    final Future<?> clientClose = pool.submit(() -> {
                        start.await();
                        client.closeConnection();
                        return null;
                    });
                    final Future<?> serverClose = pool.submit(() -> {
                        start.await();
                        serverSide.closeConnection();
                        return null;
                    });
                    start.countDown();
                    Fixtures.await(clientClose);
                    Fixtures.await(serverClose);
                    client.awaitClosed();
                    serverSide.awaitClosed();
                    assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
                            .as("%d번째 종료가 마무리 기한을 기다리지 않고 끝난다", round)
                            .isLessThan(FINISH_MARGIN_MS);
                    client.stop();
                    serverSide.stop();

                    assertThat(client.closedNotices())
                            .as("%d번째 클라이언트 알림", round)
                            .hasSize(1);
                    assertThat(serverSide.closedNotices())
                            .as("%d번째 서버 쪽 알림", round)
                            .hasSize(1);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
