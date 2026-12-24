package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.ByteBufAllocator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;

final class TlsPipePair {
    static final String LOCALHOST = "localhost";
    static final byte[] HELLO = "hello strand".getBytes(StandardCharsets.UTF_8);
    private final TlsPipeTest.CapturedWire toServer;
    private final TlsPipeTest.CapturedWire toClient;
    private final TlsSizes tlsSizes;
    private final TlsPipe clientPipe;
    private final TlsPipe serverPipe;

    private TlsPipePair(
            final TlsPipeTest.CapturedWire toServer,
            final TlsPipeTest.CapturedWire toClient,
            final TlsSizes tlsSizes,
            final TlsPipe clientPipe,
            final TlsPipe serverPipe) {
        this.toServer = toServer;
        this.toClient = toClient;
        this.tlsSizes = tlsSizes;
        this.clientPipe = clientPipe;
        this.serverPipe = serverPipe;
    }

    static TlsPipePair open(
            final TlsPipeTest.CapturedWire toServer,
            final TlsPipeTest.CapturedWire toClient,
            final ByteBufAllocator allocator,
            final SSLEngine clientEngine,
            final SSLEngine serverEngine,
            final ByteBufAllocator clientAllocator)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
        final TlsPipe client = new TlsPipe(clientEngine, sizes, clientAllocator, toServer);
        final TlsPipe server = new TlsPipe(serverEngine, sizes, allocator, toClient);
        return new TlsPipePair(toServer, toClient, sizes, client, server);
    }

    static TlsPipePair open(
            final TlsPipeTest.CapturedWire toServer,
            final TlsPipeTest.CapturedWire toClient,
            final ByteBufAllocator allocator)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return open(
                toServer,
                toClient,
                allocator,
                TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1),
                TlsEngines.server(TlsTestSupport.server()),
                allocator);
    }

    TlsPipe client() {
        return clientPipe;
    }

    TlsPipe server() {
        return serverPipe;
    }

    TlsSizes sizes() {
        return tlsSizes;
    }

    void deliver(final TlsPipeTest.CapturedWire from, final TlsPipe destination) throws IOException {
        final byte[] all = from.take();
        for (int offset = 0; offset < all.length; offset += tlsSizes.packetBufferSize()) {
            final int length = Math.min(tlsSizes.packetBufferSize(), all.length - offset);
            destination.feed(slice(all, offset, length));
        }
    }

    void handshake() throws IOException {
        for (int round = 0;
                round < 50 && !(clientPipe.handshakeComplete() && serverPipe.handshakeComplete());
                round++) {
            clientPipe.pump();
            deliver(toServer, serverPipe);
            serverPipe.pump();
            deliver(toClient, clientPipe);
        }
        assertThat(clientPipe.handshakeComplete()).isTrue();
        assertThat(serverPipe.handshakeComplete()).isTrue();
    }

    static byte[] slice(final byte[] all, final int offset, final int length) {
        final byte[] piece = new byte[length];
        System.arraycopy(all, offset, piece, 0, length);
        return piece;
    }
}
