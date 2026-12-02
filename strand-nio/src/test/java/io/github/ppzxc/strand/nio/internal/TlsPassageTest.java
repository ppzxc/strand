package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.UnnecessaryModifier")
@PolicyException(
        rule = "PMD.UnnecessaryModifier",
        reason =
                "The project requires explicit final on locals; Java makes try-with-resources variables final implicitly.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class TlsPassageTest {
    private static final String LOCALHOST = "localhost";

    private @Nullable TlsPassage client;
    private @Nullable TlsPassage server;
    private TlsSizes sizes;
    private final byte[] inboundSource;
    private final Inbound inbound;

    TlsPassageTest() {
        inboundSource = new byte[] {1, 2, 3};
        inbound = Inbound.bytes(inboundSource);
    }

    @AfterEach
    void close() {
        if (client != null) {
            client.close();
        }
        if (server != null) {
            server.close();
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The loopback channels transfer to the client and server TLS passages, which @AfterEach closes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void openPair(final SSLContext clientContext, final String host)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {

        final TcpLoopback pair = TcpLoopback.open();
        sizes = TlsSizes.of(TlsTestSupport.client());
        final int port = pair.clientPort();
        final SSLEngine clientEngine = TlsEngines.client(clientContext, host, port);
        client = new TlsPassage(TcpPassage.of(pair.client, sizes.packetBufferSize()), clientEngine, sizes);
        server = new TlsPassage(
                TcpPassage.of(pair.peer().channel(), sizes.packetBufferSize()),
                TlsEngines.server(TlsTestSupport.server()),
                sizes);
    }

    private void openPair() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        openPair(TlsTestSupport.client(), LOCALHOST);
    }

    private static CompletableFuture<byte[]> drive(
            final TlsPassage passage, final byte[] toWrite, final int expectedRead) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                final ByteArrayOutputStream read = new ByteArrayOutputStream();
                int offset = 0;
                final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while ((!passage.handshakeComplete()
                                || offset < toWrite.length
                                || read.size() < expectedRead
                                || passage.pendingOutput())
                        && System.nanoTime() < limit) {
                    offset += passage.writeBytes(toWrite, offset, toWrite.length - offset);
                    final Inbound inbound = passage.await(20, true, offset < toWrite.length || passage.pendingOutput());
                    if (inbound.kind() == Inbound.Kind.BYTES) {
                        read.write(inbound.data(), 0, inbound.data().length);
                    }
                }
                return read.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static void pumpUntilFailure(final TlsPassage passage) throws IOException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < limit) {
            passage.await(20, true, false);
        }
    }

    private static void rawHandshake(final SocketChannel channel, final SSLEngine engine) {
        try {
            engine.beginHandshake();
            final ByteBuffer inbound = ByteBuffer.allocate(64 * 1024);
            final ByteBuffer out = ByteBuffer.allocate(64 * 1024);
            final ByteBuffer app = ByteBuffer.allocate(64 * 1024);
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            boolean finished = false;
            while (!finished && System.nanoTime() < limit) {
                finished = handshakeStep(channel, engine, inbound, out, app);
            }
        } catch (IOException e) {
            assertThat(e).isInstanceOf(SSLException.class);
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This TLS test must inspect JDK SSLEngine status to drive each handshake step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static boolean handshakeStep(
            final SocketChannel channel,
            final SSLEngine engine,
            final ByteBuffer inbound,
            final ByteBuffer out,
            final ByteBuffer app)
            throws IOException {
        final boolean finished;
        switch (engine.getHandshakeStatus()) {
            case NEED_TASK:
                runTasks(engine);
                finished = false;
                break;
            case NEED_WRAP:
                wrapHandshake(channel, engine, out);
                finished = false;
                break;
            case NEED_UNWRAP:
                finished = unwrapHandshake(channel, engine, inbound, app);
                break;
            default:
                finished = true;
        }
        return finished;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This TLS test must retrieve delegated tasks directly from the JDK SSLEngine.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void runTasks(final SSLEngine engine) {
        Runnable task = engine.getDelegatedTask();
        while (task != null) {
            task.run();
            task = engine.getDelegatedTask();
        }
    }

    private static void wrapHandshake(final SocketChannel channel, final SSLEngine engine, final ByteBuffer out)
            throws IOException {
        out.clear();
        engine.wrap(ByteBuffer.allocate(0), out);
        out.flip();
        while (out.hasRemaining()) {
            channel.write(out);
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This TLS test must inspect the JDK SSLEngineResult status after unwrap.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static boolean unwrapHandshake(
            final SocketChannel channel, final SSLEngine engine, final ByteBuffer inbound, final ByteBuffer app)
            throws IOException {
        inbound.flip();
        final SSLEngineResult result = inbound.hasRemaining() ? engine.unwrap(inbound, app) : null;
        inbound.compact();
        final boolean finished = (result == null || result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW)
                && channel.read(inbound) < 0;
        if (!finished) {
            app.clear();
        }
        return finished;
    }

    @Nested
    @NullMarked
    class HandshakeTests {
        @Test
        void inboundOwnsItsPayloadAndReturnsCopies() {
            inboundSource[0] = 9;
            inbound.data()[1] = 8;

            assertThat(inbound.data()).containsExactly(1, 2, 3);
        }

        @Test
        void handshakeCompletesAndPlaintextRoundTripsInBothDirections()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            openPair();
            final byte[] toServer = {1, 2, 3, 4, 5};
            final byte[] toClient = {9, 8, 7};

            final CompletableFuture<byte[]> clientRead = drive(client, toServer, toClient.length);
            final CompletableFuture<byte[]> serverRead = drive(server, toClient, toServer.length);

            softly.assertThat(serverRead.get(25, TimeUnit.SECONDS)).isEqualTo(toServer);
            softly.assertThat(clientRead.get(25, TimeUnit.SECONDS)).isEqualTo(toClient);
            softly.assertThat(client.handshakeComplete()).isTrue();
            softly.assertThat(server.handshakeComplete()).isTrue();
            softly.assertAll();
        }

        @Test
        void writeConsumesAtMostOneRecordPerCallAndReportsExactlyWhatWasConsumed()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            openPair();
            final byte[] payload = new byte[100_000];
            for (int index = 0; index < payload.length; index++) {
                payload[index] = (byte) (index * 31 + 7);
            }
            final CompletableFuture<byte[]> serverRead = drive(server, new byte[0], payload.length);

            int offset = 0;
            int largest = 0;
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while ((offset < payload.length || client.pendingOutput()) && System.nanoTime() < limit) {
                final int remaining = payload.length - offset;
                final int consumed = client.writeBytes(payload, offset, remaining);
                softly.assertThat(consumed).isBetween(0, remaining);
                if (consumed < 0 || consumed > remaining) {
                    break;
                }
                largest = Math.max(largest, consumed);
                offset += consumed;
                client.await(20, true, offset < payload.length || client.pendingOutput());
            }

            softly.assertThat(offset).isEqualTo(payload.length);

            final boolean consumedSomeBytes = largest > 0;
            softly.assertThat(consumedSomeBytes).isTrue();
            softly.assertThat(largest).isLessThanOrEqualTo(sizes.applicationBufferSize());
            softly.assertThat(serverRead.get(25, TimeUnit.SECONDS)).isEqualTo(payload);
            softly.assertAll();
        }

        @Test
        void writeConsumesNothingBeforeTheHandshakeIsComplete()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            openPair();

            softly.assertThat(client.handshakeComplete()).isFalse();
            softly.assertThat(client.writeBytes(new byte[] {1, 2, 3}, 0, 3)).isZero();
            softly.assertAll();
        }

        @Test
        void serverRejectsAClientThatDoesNotOfferTheStrandAlpnIdentifier()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {

            try (final TcpLoopback pair = TcpLoopback.open()) {
                sizes = TlsSizes.of(TlsTestSupport.client());
                server = new TlsPassage(
                        TcpPassage.of(pair.peer().channel(), sizes.packetBufferSize()),
                        TlsEngines.server(TlsTestSupport.server()),
                        sizes);
                final int port = pair.clientPort();
                final SSLEngine plainClient = TlsTestSupport.client().createSSLEngine(LOCALHOST, port);
                plainClient.setUseClientMode(true);
                final CompletableFuture<@Nullable Void> rawClient =
                        CompletableFuture.runAsync(() -> rawHandshake(pair.client, plainClient));

                assertThatThrownBy(() -> pumpUntilFailure(server))
                        .isInstanceOf(SSLException.class)
                        .hasMessageContaining("ALPN");
                pair.closeClient();
                rawClient.cancel(true);
            }
        }
    }

    @Nested
    @NullMarked
    class SecurityAndClosureTests {
        @Test
        void clientRejectsAServerWhoseCertificateDoesNotMatchTheHostName()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            openPair(TlsTestSupport.client(), "wrong.example.invalid");
            final CompletableFuture<@Nullable Void> serverSide = CompletableFuture.runAsync(() -> {
                try {
                    pumpUntilFailure(server);
                } catch (IOException e) {
                    assertThat(e).isInstanceOf(SSLException.class);
                }
            });

            assertThatThrownBy(() -> pumpUntilFailure(client)).isInstanceOf(SSLException.class);
            serverSide.cancel(true);
        }

        @Test
        void clientRejectsAnUntrustedServerCertificate()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            openPair(TlsTestSupport.stranger(), LOCALHOST);
            final CompletableFuture<@Nullable Void> serverSide = CompletableFuture.runAsync(() -> {
                try {
                    pumpUntilFailure(server);
                } catch (IOException e) {
                    assertThat(e).isInstanceOf(SSLException.class);
                }
            });

            assertThatThrownBy(() -> pumpUntilFailure(client)).isInstanceOf(SSLException.class);
            serverSide.cancel(true);
        }

        @Test
        @SuppressWarnings("PMD.LawOfDemeter")
        @PolicyException(
                rule = "PMD.LawOfDemeter",
                reason = "This test inspects JDK SSLEngine parameters to verify the TLS hostname policy.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void enginesNeverEnableProtocolsBelowTls12()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            final SSLEngine clientEngine = TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1);
            final SSLEngine serverEngine = TlsEngines.server(TlsTestSupport.server());

            softly.assertThat(Arrays.asList(clientEngine.getEnabledProtocols()))
                    .isSubsetOf("TLSv1.2", "TLSv1.3")
                    .isNotEmpty();
            softly.assertThat(Arrays.asList(serverEngine.getEnabledProtocols()))
                    .isSubsetOf("TLSv1.2", "TLSv1.3")
                    .isNotEmpty();
            softly.assertThat(clientEngine.getUseClientMode()).isTrue();
            softly.assertThat(serverEngine.getUseClientMode()).isFalse();
            softly.assertThat(clientEngine.getSSLParameters().getEndpointIdentificationAlgorithm())
                    .isEqualTo("HTTPS");
            softly.assertAll();
        }

        @Test
        void peerCloseIsReportedAsEnd() throws IOException, InterruptedException, ExecutionException, TimeoutException {
            openPair();
            final CompletableFuture<byte[]> serverDone = drive(server, new byte[0], 0);
            drive(client, new byte[0], 0).get(25, TimeUnit.SECONDS);
            serverDone.get(25, TimeUnit.SECONDS);

            client.shutdownOutput();

            Inbound seen = Inbound.none();
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (seen.kind() != Inbound.Kind.END && System.nanoTime() < limit) {
                seen = server.await(50, true, false);
            }
            assertThat(seen.kind()).isEqualTo(Inbound.Kind.END);
        }

        @Test
        void pollWithoutInputReturnsNoneImmediately()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            openPair();

            assertThat(client.await(0).kind()).isEqualTo(Inbound.Kind.NONE);
        }

        @Test
        void waitingOnlyForWriteReturnsAtOnceWhenThePassageCanTakePlaintextAndZeroLengthWritesNothing()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            openPair();
            final CompletableFuture<byte[]> serverDone = drive(server, new byte[0], 0);
            drive(client, new byte[0], 0).get(25, TimeUnit.SECONDS);
            serverDone.get(25, TimeUnit.SECONDS);

            final long start = System.nanoTime();
            final Inbound inbound = client.await(5_000, false, true);

            softly.assertThat(inbound.kind()).isEqualTo(Inbound.Kind.NONE);
            softly.assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
                    .isLessThan(2_000);
            softly.assertThat(client.writeBytes(new byte[4], 0, 0)).isZero();
            softly.assertAll();
        }

        @Test
        void pendingCiphertextBlocksFurtherPlaintextConsumption()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
            final TlsSizes passageSizes = TlsSizes.of(TlsTestSupport.client());
            try (final InMemoryPassage clientTransport = pair.first();
                    final InMemoryPassage serverTransport = pair.second();
                    final TlsPassage clientPassage = new TlsPassage(
                            clientTransport, TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1), passageSizes);
                    final TlsPassage serverPassage =
                            new TlsPassage(serverTransport, TlsEngines.server(TlsTestSupport.server()), passageSizes)) {
                final CompletableFuture<byte[]> serverDone = drive(serverPassage, new byte[0], 0);
                drive(clientPassage, new byte[0], 0).get(25, TimeUnit.SECONDS);
                serverDone.get(25, TimeUnit.SECONDS);
                clientTransport.writeCapacity(0);
                final byte[] chunk = new byte[1 << 20];

                softly.assertThat(clientPassage.writeBytes(chunk, 0, chunk.length))
                        .isPositive();
                softly.assertThat(clientPassage.pendingOutput()).isTrue();
                softly.assertThat(clientPassage.writeBytes(chunk, 0, chunk.length))
                        .isZero();
            }
            softly.assertAll();
        }
    }
}
