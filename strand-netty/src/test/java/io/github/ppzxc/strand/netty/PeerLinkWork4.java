package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
class PeerLinkWork4 extends PeerLinkWork3 {
    void readLoop() {
        final byte[] buffer = new byte[16 * 1024];
        try {
            final InputStream input = socket.getInputStream();
            for (; ; ) {
                final int count = input.read(buffer);
                if (count < 0) {
                    connectionEnded.set(true);
                    return;
                }
                final byte[] chunk = copyPrefix(buffer, count);
                lock.lock();
                try {
                    appendEvents(EndpointFeed.receive(peer, chunk));
                    flush();
                } finally {
                    lock.unlock();
                }
            }
        } catch (IOException e) {
            connectionEnded.set(true);
        }
    }

    void run(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            action.accept(peer);
            flush();
        } finally {
            lock.unlock();
        }
    }
}
