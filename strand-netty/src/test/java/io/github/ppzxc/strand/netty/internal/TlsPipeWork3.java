package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class TlsPipeWork3 extends TlsPipeWork2 {
    void pipes() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        pipes(
                TlsEngines.client(TlsTestSupport.client(), LOCALHOST, 1),
                TlsEngines.server(TlsTestSupport.server()),
                allocator);
    }

    void deliver(final TlsPipeTest.CapturedWire from, final TlsPipe destination) throws IOException {
        final byte[] all = from.take();
        for (int offset = 0; offset < all.length; offset += sizes.packetBufferSize()) {
            final int length = Math.min(sizes.packetBufferSize(), all.length - offset);
            destination.feed(slice(all, offset, length));
        }
    }
}
