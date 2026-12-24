package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

class TlsPassageContractTest extends PassageContract {
    private static final int SMALL_BUFFER = 4096;

    private final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());

    private @Nullable TlsPassage peerPassage;

    @Override
    protected Passage create() {
        return open(0);
    }

    @Override
    protected Passage peer() {
        return Objects.requireNonNull(peerPassage);
    }

    @Override
    protected Passage createBlockable() {
        return open(SMALL_BUFFER);
    }

    @Override
    protected byte[] unblockWrites(final Passage blocked) throws IOException {
        return peer().await(10).data();
    }

    private Passage open(final int bufferBytes) {
        try {
            final TcpLoopback link = TcpLoopback.open(bufferBytes);
            final TlsPassage client = new TlsPassage(
                    TcpPassage.of(link.client, sizes.packetBufferSize()),
                    TlsEngines.client(TlsTestSupport.client(), "localhost", link.clientPort()),
                    sizes);
            final TlsPassage server = new TlsPassage(
                    TcpPassage.of(link.peer().channel(), sizes.packetBufferSize()),
                    TlsEngines.server(TlsTestSupport.server()),
                    sizes);
            passOneByte(client, server);
            passOneByte(server, client);
            peerPassage = server;
            return client;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void passOneByte(final TlsPassage from, final TlsPassage receiver) throws IOException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        int written = 0;
        int read = 0;
        while (read == 0) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("TLS 핸드셰이크가 끝나지 않았다");
            }
            written += from.writeBytes(new byte[1], 0, 1 - written);
            from.await(0);
            read = receiver.await(1).data().length;
        }
    }
}
