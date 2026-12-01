package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.UnnecessaryModifier"})
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class TlsPassageEdgeTest {
    private static final class ScriptedTransport implements Passage {
        final Queue<Inbound> inbox = new ArrayDeque<>();
        int acceptLimit = Integer.MAX_VALUE;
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
        public int writeBytes(byte[] bytes, int offset, final int length) {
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
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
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
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
            transport.enqueue(Inbound.end());

            softly.assertThat(passage.await(0, true, false).kind()).isEqualTo(Inbound.Kind.END);
            softly.assertThat(passage.await(0, true, false).kind()).isEqualTo(Inbound.Kind.END);
            softly.assertAll();
        }
    }

    @Test
    void aCiphertextChunkLargerThanTheReceiveSpaceIsAProtocolFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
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
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
            transport.enqueue(Inbound.bytes(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));

            assertThatThrownBy(() -> passage.await(0, true, false)).isInstanceOf(SSLException.class);
        }
    }

    @SuppressWarnings({"try"})
    @PolicyException(
            rule = "try",
            reason =
                    "This test calls close before scope exit to verify the TLS passage delegates closure to its transport.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void wakeupShutdownOutputAndCloseReachTheTransport()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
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
        try (final ScriptedTransport transport = new ScriptedTransport();
                final TlsPassage passage = client(transport)) {
            softly.assertThat(NioTestMessages.write(
                            passage, NioTestMessages.largeRequests().get(0), 0))
                    .isZero();
            softly.assertThat(passage.peerPrincipalOr("fallback")).isEqualTo("fallback");
            softly.assertAll();
        }
    }
}
