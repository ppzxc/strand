package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TlsPipeTest {

    private static final String LOCALHOST = "localhost";
    private static final byte[] HELLO = "hello strand".getBytes(StandardCharsets.UTF_8);

    private final CapturedWire toServer = new CapturedWire();
    private final CapturedWire toClient = new CapturedWire();
    private final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    private TlsSizes sizes;
    private TlsPipe client;
    private TlsPipe server;

    private static final class CapturedWire implements TlsPipe.WriteSink {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int budget = Integer.MAX_VALUE;
        boolean failing;

        @Override
        public int write(final ByteBuffer source) throws IOException {
            if (failing) {
                throw new IOException("선이 끊겼다");
            }
            final int count = Math.min(source.remaining(), budget);
            final byte[] copy = new byte[count];
            source.get(copy);
            bytes.write(copy);
            budget = budget == Integer.MAX_VALUE ? budget : budget - count;
            return count;
        }

        byte[] take() {
            final byte[] taken = bytes.toByteArray();
            bytes.reset();
            return taken;
        }
    }

    private void pipes(
            final SSLEngine clientEngine, final SSLEngine serverEngine, final ByteBufAllocator clientAllocator)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        sizes = TlsSizes.of(TlsTestSupport.client());
        client = new TlsPipe(clientEngine, sizes, clientAllocator, toServer);
        server = new TlsPipe(serverEngine, sizes, allocator, toClient);
    }

    private void pipes() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        pipes(
                TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1),
                TlsEngines.server(TlsTestSupport.server()),
                allocator);
    }

    private void deliver(final CapturedWire from, final TlsPipe destination) throws IOException {
        final byte[] all = from.take();
        for (int offset = 0; offset < all.length; offset += sizes.packetBufferSize()) {
            final int length = Math.min(sizes.packetBufferSize(), all.length - offset);
            final byte[] piece = new byte[length];
            System.arraycopy(all, offset, piece, 0, length);
            destination.feed(piece);
        }
    }

    private void handshake() throws IOException {
        for (int round = 0; round < 50 && !(client.handshakeComplete() && server.handshakeComplete()); round++) {
            client.pump();
            deliver(toServer, server);
            server.pump();
            deliver(toClient, client);
        }
        assertThat(client.handshakeComplete()).isTrue();
        assertThat(server.handshakeComplete()).isTrue();
    }

    @Test
    void plaintextWrittenByOneSideArrivesAtTheOtherAndTheReportedConsumptionIsExact()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();

        final int consumed = client.writePlain(HELLO, 0, HELLO.length);
        deliver(toServer, server);

        softly.assertThat(consumed).isEqualTo(HELLO.length);
        softly.assertThat(server.pollPlain()).isEqualTo(HELLO);
        softly.assertThat(server.pollPlain()).isNull();
        softly.assertThat(client.pendingOutput()).isFalse();
        softly.assertThat(server.canAcceptRead()).isTrue();
        softly.assertAll();
    }

    @Test
    void nothingIsConsumedBeforeTheHandshakeEndsOrForAnEmptyRequest()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();

        softly.assertThat(client.writePlain(HELLO, 0, HELLO.length)).isZero();
        handshake();
        softly.assertThat(client.writePlain(HELLO, 0, 0)).isZero();
        softly.assertAll();
    }

    @Test
    void ciphertextThatTheChannelDoesNotAcceptKeepsTheSingleDataSlotAndBlocksTheNextWrap()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();
        toServer.budget = 5;

        final int first = client.writePlain(HELLO, 0, HELLO.length);
        final int whileBlocked = client.writePlain(HELLO, 0, HELLO.length);

        softly.assertThat(first).isEqualTo(HELLO.length);
        softly.assertThat(client.pendingOutput()).isTrue();
        softly.assertThat(whileBlocked).isZero();

        toServer.budget = Integer.MAX_VALUE;
        client.pump();
        deliver(toServer, server);

        softly.assertThat(client.pendingOutput()).isFalse();
        softly.assertThat(server.pollPlain()).isEqualTo(HELLO);
        softly.assertThat(client.writePlain(HELLO, 0, HELLO.length)).isEqualTo(HELLO.length);
        softly.assertAll();
    }

    @Test
    void closeNotifyEndsThePeerAndLaterBytesAreDiscardedWithoutSpinning()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();

        client.shutdownOutput();
        deliver(toServer, server);
        softly.assertThat(server.peerEnded()).isTrue();
        server.feed(new byte[] {23, 3, 3, 0, 1, 0});
        server.pump();

        softly.assertThat(server.peerEnded()).isTrue();
        softly.assertThat(server.pollPlain()).isNull();
        softly.assertAll();
    }

    @Test
    void anOversizedCiphertextPieceIsRejectedBecauseItExceedsTheReceiveSpace()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        pipes();

        assertThatThrownBy(() -> client.feed(new byte[2 * sizes.packetBufferSize() + 1]))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("받는 암호문 공간");
    }

    @Test
    void aPeerThatDoesNotNegotiateTheStrandProtocolIsRejectedAfterTheHandshake()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SSLEngine noAlpn = TlsTestSupport.client().createSSLEngine(LOCALHOST, 1);
        noAlpn.setUseClientMode(true);
        pipes(noAlpn, TlsEngines.server(TlsTestSupport.server()), allocator);

        assertThatThrownBy(this::handshake).isInstanceOf(SSLException.class).hasMessageContaining("ALPN");
    }

    @Test
    void renegotiationAfterTheHandshakeIsRefusedOnTls12()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SSLEngine clientEngine = TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1);
        final SSLEngine serverEngine = TlsEngines.server(TlsTestSupport.server());
        clientEngine.setEnabledProtocols(new String[] {"TLSv1.2"});
        serverEngine.setEnabledProtocols(new String[] {"TLSv1.2"});
        pipes(clientEngine, serverEngine, allocator);
        handshake();

        clientEngine.beginHandshake();

        assertThatThrownBy(client::pump).isInstanceOf(SSLException.class).hasMessageContaining("재협상");
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test inspects the JSSE SSLEngine session protocol to distinguish TLS 1.3 post-handshake messages.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void aPostHandshakeMessageOnTls13IsNotRenegotiation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final SSLEngine clientEngine = TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1);
        pipes(clientEngine, TlsEngines.server(TlsTestSupport.server()), allocator);
        handshake();
        softly.assertThat(clientEngine.getSession().getProtocol()).isEqualTo("TLSv1.3");

        clientEngine.beginHandshake();
        client.pump();
        deliver(toServer, server);
        server.pump();
        deliver(toClient, client);

        softly.assertThat(client.peerEnded()).isFalse();
        softly.assertThat(client.writePlain(HELLO, 0, HELLO.length)).isEqualTo(HELLO.length);
        softly.assertAll();
    }

    @Test
    void releasingReturnsTheCiphertextBuffersThatNeverReachedTheChannel()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();
        toServer.budget = 0;
        client.writePlain(HELLO, 0, HELLO.length);
        softly.assertThat(allocator.metric().usedDirectMemory()).isPositive();

        client.release();
        server.release();

        softly.assertThat(allocator.metric().usedDirectMemory()).isZero();
        client.release();
        softly.assertAll();
    }

    @Test
    void thePeerPrincipalIsTheCertificateSubjectAfterTheHandshakeAndTheFallbackBefore()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        final Object fallback = new Object();

        softly.assertThat(client.peerPrincipalOr(fallback)).isSameAs(fallback);
        handshake();

        softly.assertThat(client.peerPrincipalOr(fallback)).isNotSameAs(fallback);
        softly.assertThat(client.peerPrincipalOr(fallback).toString()).contains(LOCALHOST);
        softly.assertAll();
    }

    @Test
    void aFailingChannelDuringTheCloseNotifyIsSwallowedBecauseTheOutputWasAlreadyEnding()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        handshake();
        toServer.failing = true;

        client.shutdownOutput();

        softly.assertThat(client.pendingOutput()).isTrue();
        softly.assertThatThrownBy(() -> client.writePlain(HELLO, 0, HELLO.length))
                .isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void readingStopsOnceMoreThanOnePacketOfAnUnfinishedRecordIsHeld()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        softly.assertThat(client.canAcceptRead()).isTrue();
        final byte[] first = new byte[sizes.packetBufferSize()];
        first[0] = 22;
        first[1] = 3;
        first[2] = 3;
        first[3] = (byte) (18_000 >> 8);
        first[4] = (byte) 18_000;
        client.feed(first);
        softly.assertThat(client.canAcceptRead()).isTrue();

        client.feed(new byte[100]);

        softly.assertThat(client.canAcceptRead()).isFalse();
        softly.assertAll();
    }

    @Test
    void aHandshakeMessageWaitsWhileTheChannelHoldsTheEarlierOneAndIsSentOnceItDrains()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        pipes();
        client.pump();
        toClient.budget = 0;

        deliver(toServer, server);
        server.pump();

        softly.assertThat(server.pendingOutput()).isTrue();
        toClient.budget = Integer.MAX_VALUE;
        server.pump();
        softly.assertThat(server.pendingOutput()).isFalse();
        handshake();
        softly.assertThat(client.handshakeComplete()).isTrue();
        softly.assertAll();
    }
}
