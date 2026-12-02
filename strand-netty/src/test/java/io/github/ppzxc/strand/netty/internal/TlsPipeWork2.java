package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.ByteBufAllocator;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.NullMarked;

@NullMarked
class TlsPipeWork2 extends TlsPipeWork {
    void pipes(final SSLEngine clientEngine, final SSLEngine serverEngine, final ByteBufAllocator clientAllocator)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        sizes = TlsSizes.of(TlsTestSupport.client());
        client = new TlsPipe(clientEngine, sizes, clientAllocator, toServer);
        server = new TlsPipe(serverEngine, sizes, allocator, toClient);
    }

    static byte[] slice(final byte[] all, final int offset, final int length) {
        final byte[] piece = new byte[length];
        System.arraycopy(all, offset, piece, 0, length);
        return piece;
    }
}
