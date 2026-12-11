package io.github.ppzxc.strand.test.integration.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TlsOutputStats {
    private final SSLEngine engine;
    private final Deque<ByteBuf> ciphertext;
    private final Endpoint endpoint;
    private final TlsOutputBook book;

    TlsOutputStats(
            final SSLEngine engine,
            final Deque<ByteBuf> ciphertext,
            final Endpoint endpoint,
            final TlsOutputBook book) {
        this.engine = engine;
        this.ciphertext = ciphertext;
        this.endpoint = endpoint;
        this.book = book;
    }

    boolean tlsOutboundOpen() {
        return !engine.isOutboundDone();
    }

    boolean tlsOutboundDone() {
        return engine.isOutboundDone();
    }

    int queuedCiphertextBytes() {
        int bytes = 0;
        for (final ByteBuf buffer : ciphertext) {
            bytes += buffer.readableBytes();
        }
        return bytes;
    }

    List<Integer> plaintextReports() {
        return new ArrayList<>(book.plainSizes);
    }

    List<Integer> ciphertextWrites() {
        return new ArrayList<>(book.cipherSizes);
    }

    boolean hasPendingOutput() {
        return endpoint.nextOutput() != null;
    }

    int zeroCiphertextWrites() {
        return book.zeroWrites;
    }

    int partialCiphertextWrites() {
        return book.partialWrites;
    }

    int budgetBlocks() {
        return book.budgetBlockCount;
    }

    boolean allReleased() {
        return book.allReleased();
    }
}
