package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.ValueSource;

@ParameterizedClass
@ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
class TlsPassagePeerEndTest {
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final byte[] FIRST = {1, 2, 3};
    private static final byte[] SECOND = {4, 5};
    private static final byte[] UNFINISHED_RECORD = {23, 3, 3, 0, 1, 0};

    private final TrackedResources closeables = new TrackedResources();
    private final InMemoryPassage transport;
    private final SSLEngine peerEngine;
    private final TlsPassage client;
    private final TlsPassage peer;

    TlsPassagePeerEndTest(final String protocol) throws IOException {
        final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        transport = closeables.track(pair.first());
        peerEngine = TlsRecords.server(protocol);
        client = closeables.track(
                new TlsPassage(transport, TlsEngines.client(TlsTestSupport.client(), "localhost", 1), sizes));
        peer = closeables.track(new TlsPassage(closeables.track(pair.second()), peerEngine, sizes));
    }

    @BeforeEach
    void finishTheHandshake() throws IOException {
        TlsRecords.handshake(client, peer);
    }

    @AfterEach
    void closeAll() throws IOException {
        closeables.close();
    }

    private void receive(final byte[]... records) {
        transport.inject(TlsRecords.joined(records));
    }

    private void expectFatalAlertAtThePeer() {
        assertThatThrownBy(() -> peer.await(0)).isInstanceOf(SSLException.class).hasMessageContaining("fatal alert");
    }

    @Test
    void bytesBehindThePeersCloseNotifyAreIgnoredAndTheStreamEnds() throws IOException {
        receive(TlsRecords.wrap(peerEngine, FIRST), TlsRecords.closeNotify(peerEngine), UNFINISHED_RECORD);

        assertTimeoutPreemptively(LIMIT, () -> {
            assertThat(client.await(0).data()).isEqualTo(FIRST);
            assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END);
            assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END);
        });
    }

    @Test
    void dataAheadOfACorruptRecordIsReadFirstThenTheFailureIsRaisedOnce() throws IOException {
        receive(
                TlsRecords.wrap(peerEngine, FIRST),
                TlsRecords.wrap(peerEngine, SECOND),
                TlsRecords.corrupted(peerEngine),
                TlsRecords.wrap(peerEngine, FIRST));

        assertTimeoutPreemptively(LIMIT, () -> {
            assertThat(client.await(0).data()).isEqualTo(FIRST);
            assertThat(client.await(0).data()).isEqualTo(SECOND);
            assertThatThrownBy(() -> client.await(0)).isInstanceOf(SSLException.class);
            assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END);
        });
        expectFatalAlertAtThePeer();
    }

    @Test
    void aCorruptRecordWithNothingAheadFailsAtOnceAndTheBytesBehindItAreIgnored() throws IOException {
        receive(TlsRecords.corrupted(peerEngine), TlsRecords.wrap(peerEngine, FIRST));

        assertThatThrownBy(() -> client.await(0)).isInstanceOf(SSLException.class);
        assertTimeoutPreemptively(
                LIMIT, () -> assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.END));
        expectFatalAlertAtThePeer();
    }

    @Test
    void aWriteWhileTheFailureWaitsReportsThatFailureAndKeepsTheData() throws IOException {
        receive(
                TlsRecords.wrap(peerEngine, FIRST),
                TlsRecords.wrap(peerEngine, SECOND),
                TlsRecords.corrupted(peerEngine));

        assertThat(client.await(0).data()).isEqualTo(FIRST);
        final Throwable refused = catchThrowable(() -> client.writeBytes(FIRST, 0, FIRST.length));
        assertThat(client.await(0).data()).isEqualTo(SECOND);
        final Throwable raised = catchThrowable(() -> client.await(0));

        assertThat(raised).isInstanceOf(SSLException.class);
        assertThat(refused).isInstanceOf(OutputFailedException.class).cause().isSameAs(raised);
    }

    @Test
    void anAlertBlockedByTheTransportIsSentWhenWritesResume() throws IOException {
        transport.writeCapacity(0);
        receive(TlsRecords.wrap(peerEngine, FIRST), TlsRecords.corrupted(peerEngine));

        assertThat(client.await(0).data()).isEqualTo(FIRST);
        assertThat(client.pendingOutput()).isTrue();
        transport.writeCapacity(1 << 16);
        assertThatThrownBy(() -> client.await(0)).isInstanceOf(SSLException.class);

        expectFatalAlertAtThePeer();
    }

    @Test
    void aTransportThatFailsUnderTheBlockedAlertDoesNotHideTheTlsFailure() throws IOException {
        transport.writeCapacity(0);
        receive(TlsRecords.wrap(peerEngine, FIRST), TlsRecords.corrupted(peerEngine));

        assertThat(client.await(0).data()).isEqualTo(FIRST);
        transport.failWrites();

        assertThatThrownBy(() -> client.await(0)).isInstanceOf(SSLException.class);
    }
}
