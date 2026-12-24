package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.OwnedResource;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TlsPassageEdgeTest {
    private static final class ScriptedTransport implements Passage {
        final Queue<Inbound> inbox = new ArrayDeque<>();
        int acceptLimit = Integer.MAX_VALUE;
        boolean failing;
        int written;
        boolean woken;
        boolean outputShutdown;
        boolean closed;

        void enqueue(final Inbound inbound) {
            inbox.add(inbound);
        }

        @Override
        public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
            final Inbound next = inbox.poll();
            return next == null ? Inbound.none() : next;
        }

        @Override
        public int writeBytes(byte[] bytes, int offset, final int length) throws IOException {
            if (failing) {
                throw new OutputFailedException(new IOException("쓰기 실패"));
            }
            final int count = Math.min(length, acceptLimit);
            written += count;
            return count;
        }

        @Override
        public void wakeup() {
            woken = true;
        }

        @Override
        public void shutdownOutput() {
            outputShutdown = true;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static TlsPassage client(final ScriptedTransport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
        final SSLEngine engine = TlsEngines.client(TlsTestSupport.client(), "localhost", 1);
        return new TlsPassage(transport, engine, sizes);
    }

    @Test
    void ciphertextTheTransportCannotTakeStaysPendingAndNoPlaintextIsConsumed()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            transport.acceptLimit = 0;
            passage.await(0, true, true);

            softly.assertThat(passage.pendingOutput()).isTrue();
            softly.assertThat(passage.writeBytes(new byte[] {1, 2, 3}, 0, 3)).isZero();
            softly.assertThat(transport.written).isZero();
            transport.acceptLimit = 10;
            passage.await(0, true, true);
            softly.assertThat(transport.written).isPositive();
            softly.assertAll();
        }
    }

    @Test
    void aTransportEndWithoutCloseNotifyIsReportedAsEndEveryTime()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            transport.enqueue(Inbound.end());

            softly.assertThat(passage.await(0, true, false).kind()).isEqualTo(Inbound.Kind.END);
            softly.assertThat(passage.await(0, true, false).kind()).isEqualTo(Inbound.Kind.END);
            softly.assertAll();
        }
    }

    @Test
    void aCiphertextChunkLargerThanTheReceiveSpaceIsAProtocolFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            transport.enqueue(Inbound.bytes(
                    new byte[3 * TlsSizes.of(TlsTestSupport.client()).packetBufferSize()]));

            assertThatThrownBy(() -> passage.await(0, true, false))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("암호문");
        }
    }

    @Test
    void garbageInsteadOfARecordFailsTheHandshake()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            transport.enqueue(Inbound.bytes(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));

            assertThatThrownBy(() -> passage.await(0, true, false)).isInstanceOf(SSLException.class);
        }
    }

    @Test
    void aFailedHandshakeTellsThePeerWithAFatalAlert()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        try (TlsPassage stranger = new TlsPassage(
                        pair.first(), TlsEngines.client(TlsTestSupport.stranger(), "localhost", 1), sizes);
                TlsPassage server = new TlsPassage(pair.second(), TlsEngines.server(TlsTestSupport.server()), sizes)) {
            stranger.await(0);
            assertThatThrownBy(() -> {
                        for (int round = 0; round < 20; round++) {
                            server.await(0);
                            stranger.await(0);
                        }
                    })
                    .isInstanceOf(SSLException.class)
                    .hasMessageContaining("PKIX");

            assertThatThrownBy(() -> server.await(0))
                    .isInstanceOf(SSLException.class)
                    .hasMessageContaining("fatal alert");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aTransportThatCannotTakeTheAlertDoesNotHideTheHandshakeFailure(final boolean failing)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            passage.await(0, true, false);
            transport.acceptLimit = 0;
            transport.failing = failing;
            transport.enqueue(Inbound.bytes(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));

            assertThatThrownBy(() -> passage.await(0, true, false)).isInstanceOf(SSLException.class);
        }
    }

    @Test
    void wakeupShutdownOutputAndCloseReachTheTransport()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (ScriptedTransport transport = new ScriptedTransport();
                OwnedResource<TlsPassage> ownedPassage = OwnedResource.own(client(transport), TlsPassage::close)) {
            final TlsPassage passage = ownedPassage.resource();
            passage.wakeup();
            passage.shutdownOutput();
            passage.close();

            softly.assertThat(transport.woken).isTrue();
            softly.assertThat(transport.outputShutdown).isTrue();
            softly.assertThat(transport.closed).isTrue();
            softly.assertAll();
        }
    }

    @Test
    void messageWritesAreAdaptedToBytesWrites()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (ScriptedTransport transport = new ScriptedTransport();
                TlsPassage passage = client(transport)) {
            softly.assertThat(NioTestMessages.write(
                            passage, NioTestMessages.largeRequests().get(0), 0))
                    .isZero();
            softly.assertThat(passage.peerPrincipalOr("fallback")).isEqualTo("fallback");
            softly.assertAll();
        }
    }
}
