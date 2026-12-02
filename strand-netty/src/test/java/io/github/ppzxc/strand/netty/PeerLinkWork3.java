package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
class PeerLinkWork3 extends PeerLinkWork2 implements AutoCloseable {
    byte[] runDetached(final Consumer<Endpoint> action) {
        final byte[] detached;
        lock.lock();
        try {
            action.accept(peer);
            final ByteArrayOutputStream collected = new ByteArrayOutputStream();
            for (EndpointOutput output = peer.nextOutput(); output != null; output = peer.nextOutput()) {
                collected.write(output.bytes(), 0, output.length());
                peer.outputProgress(output.id(), output.length());
            }
            appendEvents(EndpointFeed.drain(peer));
            detached = collected.toByteArray();
        } finally {
            lock.unlock();
        }
        return detached;
    }

    void flush() {
        try {
            final OutputStream out = socket.getOutputStream();
            for (EndpointOutput output = peer.nextOutput(); output != null; output = peer.nextOutput()) {
                out.write(output.bytes(), 0, output.length());
                peer.outputProgress(output.id(), output.length());
            }
            out.flush();
        } catch (IOException e) {
            connectionEnded.set(true);
        }
        appendEvents(EndpointFeed.drain(peer));
    }

    @Override
    public void close() {
        disconnect();
    }
}
