package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import javax.net.ssl.SSLEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TlsPassageBlockedOutputTest {
    private static final int KEY_UPDATES = 10;
    private static final int KEY_UPDATE_BODY = 10_000;

    private final TrackedResources closeables = new TrackedResources();
    private final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
    private final InMemoryPassage.PassagePair transports = InMemoryPassage.streams();
    private final InMemoryPassage clientTransport = closeables.track(transports.first());
    private final SSLEngine serverEngine = TlsEngines.server(TlsTestSupport.server());
    private final TlsPassage client;
    private final TlsPassage server;

    TlsPassageBlockedOutputTest() throws IOException {
        client = closeables.track(
                new TlsPassage(clientTransport, TlsEngines.client(TlsTestSupport.client(), "localhost", 1), sizes));
        server = closeables.track(new TlsPassage(closeables.track(transports.second()), serverEngine, sizes));
    }

    @BeforeEach
    void finishTheHandshake() throws IOException {
        for (int round = 0; round < 20; round++) {
            client.await(0);
            server.await(0);
        }
        assertThat(client.handshakeComplete() && server.handshakeComplete()).isTrue();
    }

    @AfterEach
    void closeAll() throws IOException {
        closeables.close();
    }

    private int readWhileThePeerUpdatesItsKeys() throws IOException {
        final byte[] chunk = new byte[KEY_UPDATE_BODY];
        int read = 0;
        for (int round = 0; round < KEY_UPDATES; round++) {
            serverEngine.beginHandshake();
            server.await(0);
            server.writeBytes(chunk, 0, chunk.length);
            read += client.await(0).data().length;
        }
        return read;
    }

    private void failTheClientsWrite(final boolean whileWaiting) throws IOException {
        if (whileWaiting) {
            clientTransport.writeCapacity(0);
            client.writeBytes(new byte[1], 0, 1);
            clientTransport.failWrites();
            client.await(0);
        } else {
            clientTransport.failWrites();
            client.writeBytes(new byte[1], 0, 1);
        }
    }

    @Test
    void repeatedKeyUpdatesWhileTheWriteIsBlockedLeaveThePeersDataUnreadUntilTheWriteResumes() throws IOException {
        clientTransport.writeCapacity(0);

        final int read = readWhileThePeerUpdatesItsKeys();

        final int rest = KEY_UPDATES * KEY_UPDATE_BODY - read;
        assertThat(rest).isPositive();
        clientTransport.writeCapacity(1 << 20);
        assertThat(PassageContractCore.pollBytes(client, rest)).hasSize(rest);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFailedTransportWriteIsReportedOnceAndWhatThePeerSentIsStillRead(final boolean whileWaiting)
            throws IOException {
        final byte[] answer = {1, 2, 3};

        assertThatThrownBy(() -> failTheClientsWrite(whileWaiting)).isInstanceOf(OutputFailedException.class);
        serverEngine.beginHandshake();
        server.await(0);
        server.writeBytes(answer, 0, answer.length);
        server.shutdownOutput();

        assertThat(PassageContractCore.pollBytes(client, answer.length)).isEqualTo(answer);
        client.await(0);
        assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END);
        assertThat(client.pendingOutput()).isFalse();
    }

    @Test
    void aWriteAfterThePeersCloseNotifyStillReachesAPeerThatClosedOnlyItsOwnOutput() throws IOException {
        final byte[] late = {1, 2, 3};
        clientTransport.inject(TlsRecords.closeNotify(serverEngine));

        client.await(0);
        assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END);
        assertThat(client.writeBytes(late, 0, late.length)).isEqualTo(late.length);
        assertThat(server.await(0).data()).isEqualTo(late);
    }
}
