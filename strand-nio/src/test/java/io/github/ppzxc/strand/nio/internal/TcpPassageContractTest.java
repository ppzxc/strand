package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class TcpPassageContractTest extends PassageContract {
    private static final int SMALL_BUFFER = 4096;

    private Passage peerPassage;

    @Override
    protected Passage create() {
        try {
            final TcpLoopback link = TcpLoopback.open();
            peerPassage = TcpPassage.of(link.peer().channel());
            return TcpPassage.of(link.client);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected Passage peer() {
        return peerPassage;
    }

    @Override
    protected Passage createBlockable() {
        try {
            final TcpLoopback link = TcpLoopback.open(SMALL_BUFFER);
            peerPassage = TcpPassage.of(link.peer().channel());
            return TcpPassage.of(link.client);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected byte[] unblockWrites(Passage blocked) throws IOException {
        return peerPassage.await(10).data();
    }
}
