package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.netty.buffer.UnpooledByteBufAllocator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class TlsPipeTest {
    final CapturedWire toServer = new CapturedWire();
    final CapturedWire toClient = new CapturedWire();
    final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);

    static final class CapturedWire implements TlsPipe.WriteSink {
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

    @Test
    void plaintextWrittenByOneSideArrivesAtTheOtherAndTheReportedConsumptionIsExact()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.handshake();

        final int consumed = pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length);
        pair.deliver(toServer, pair.server());

        softly.assertThat(consumed).isEqualTo(TlsPipePair.HELLO.length);
        softly.assertThat(pair.server().pollPlain()).isEqualTo(TlsPipePair.HELLO);
        softly.assertThat(pair.server().pollPlain()).isNull();
        softly.assertThat(pair.client().pendingOutput()).isFalse();
        softly.assertThat(pair.server().canAcceptRead()).isTrue();
        softly.assertAll();
    }

    @Test
    void nothingIsConsumedBeforeTheHandshakeEndsOrForAnEmptyRequest()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);

        softly.assertThat(pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length))
                .isZero();
        pair.handshake();
        softly.assertThat(pair.client().writePlain(TlsPipePair.HELLO, 0, 0)).isZero();
        softly.assertAll();
    }

    @Test
    void ciphertextThatTheChannelDoesNotAcceptKeepsTheSingleDataSlotAndBlocksTheNextWrap()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.handshake();
        toServer.budget = 5;

        final int first = pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length);
        final int whileBlocked = pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length);

        softly.assertThat(first).isEqualTo(TlsPipePair.HELLO.length);
        softly.assertThat(pair.client().pendingOutput()).isTrue();
        softly.assertThat(whileBlocked).isZero();

        toServer.budget = Integer.MAX_VALUE;
        pair.client().pump();
        pair.deliver(toServer, pair.server());

        softly.assertThat(pair.client().pendingOutput()).isFalse();
        softly.assertThat(pair.server().pollPlain()).isEqualTo(TlsPipePair.HELLO);
        softly.assertThat(pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length))
                .isEqualTo(TlsPipePair.HELLO.length);
        softly.assertAll();
    }

    @Test
    void closeNotifyEndsThePeerAndLaterBytesAreDiscardedWithoutSpinning()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.handshake();

        pair.client().shutdownOutput();
        pair.deliver(toServer, pair.server());
        softly.assertThat(pair.server().peerEnded()).isTrue();
        pair.server().feed(new byte[] {23, 3, 3, 0, 1, 0});
        pair.server().pump();

        softly.assertThat(pair.server().peerEnded()).isTrue();
        softly.assertThat(pair.server().pollPlain()).isNull();
        softly.assertAll();
    }

    @Test
    void anOversizedCiphertextPieceIsRejectedBecauseItExceedsTheReceiveSpace()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);

        assertThatThrownBy(() -> pair.client().feed(new byte[2 * pair.sizes().packetBufferSize() + 1]))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("받는 암호문 공간");
    }

    @Test
    void aPeerThatDoesNotNegotiateTheStrandProtocolIsRejectedAfterTheHandshake()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SSLEngine noAlpn = TlsTestSupport.client().createSSLEngine(TlsPipePair.LOCALHOST, 1);
        noAlpn.setUseClientMode(true);
        final TlsPipePair pair = TlsPipePair.open(
                toServer, toClient, allocator, noAlpn, TlsEngines.server(TlsTestSupport.server()), allocator);

        assertThatThrownBy(pair::handshake).isInstanceOf(SSLException.class).hasMessageContaining("ALPN");
    }

    @Test
    void renegotiationAfterTheHandshakeIsRefusedOnTls12()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SSLEngine clientEngine = TlsEngines.client(TlsTestSupport.client(), TlsPipePair.LOCALHOST, 1);
        final SSLEngine serverEngine = TlsEngines.server(TlsTestSupport.server());
        clientEngine.setEnabledProtocols(new String[] {"TLSv1.2"});
        serverEngine.setEnabledProtocols(new String[] {"TLSv1.2"});
        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator, clientEngine, serverEngine, allocator);
        pair.handshake();

        clientEngine.beginHandshake();

        assertThatThrownBy(pair.client()::pump).isInstanceOf(SSLException.class).hasMessageContaining("재협상");
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @Test
    void aPostHandshakeMessageOnTls13IsNotRenegotiation()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final SSLEngine clientEngine = TlsEngines.client(TlsTestSupport.client(), TlsPipePair.LOCALHOST, 1);
        final TlsPipePair pair = TlsPipePair.open(
                toServer, toClient, allocator, clientEngine, TlsEngines.server(TlsTestSupport.server()), allocator);
        pair.handshake();
        softly.assertThat(clientEngine.getSession().getProtocol()).isEqualTo("TLSv1.3");

        clientEngine.beginHandshake();
        pair.client().pump();
        pair.deliver(toServer, pair.server());
        pair.server().pump();
        pair.deliver(toClient, pair.client());

        softly.assertThat(pair.client().peerEnded()).isFalse();
        softly.assertThat(pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length))
                .isEqualTo(TlsPipePair.HELLO.length);
        softly.assertAll();
    }

    @Test
    void releasingReturnsTheCiphertextBuffersThatNeverReachedTheChannel()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        pair.handshake();
        toServer.budget = 0;
        pair.client().writePlain(TlsPipePair.HELLO, 0, TlsPipePair.HELLO.length);
        softly.assertThat(allocator.metric().usedDirectMemory()).isPositive();

        pair.client().release();
        pair.server().release();

        softly.assertThat(allocator.metric().usedDirectMemory()).isZero();
        pair.client().release();
        softly.assertAll();
    }

    @Test
    void thePeerPrincipalIsTheCertificateSubjectAfterTheHandshakeAndTheFallbackBefore()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final TlsPipePair pair = TlsPipePair.open(toServer, toClient, allocator);
        final Object fallback = new Object();

        softly.assertThat(pair.client().peerPrincipalOr(fallback)).isSameAs(fallback);
        pair.handshake();

        softly.assertThat(pair.client().peerPrincipalOr(fallback)).isNotSameAs(fallback);
        softly.assertThat(pair.client().peerPrincipalOr(fallback).toString()).contains(TlsPipePair.LOCALHOST);
        softly.assertAll();
    }
}
