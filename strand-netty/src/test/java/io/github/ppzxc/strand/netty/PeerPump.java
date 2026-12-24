package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

final class PeerPump {
    private final Endpoint peer;
    private final Socket socket;
    private final ReentrantLock lock;
    private final PeerEventLog log;
    private final AtomicBoolean connectionEnded;

    PeerPump(
            final Endpoint peer,
            final Socket socket,
            final ReentrantLock lock,
            final PeerEventLog log,
            final AtomicBoolean connectionEnded) {
        this.peer = peer;
        this.socket = socket;
        this.lock = lock;
        this.log = log;
        this.connectionEnded = connectionEnded;
    }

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
                    log.appendEvents(EndpointFeed.receive(peer, chunk));
                    flush();
                } finally {
                    lock.unlock();
                }
            }
        } catch (IOException e) {
            connectionEnded.set(true);
        }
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
        log.appendEvents(EndpointFeed.drain(peer));
    }

    static byte[] copyPrefix(final byte[] buffer, final int count) {
        final byte[] chunk = new byte[count];
        System.arraycopy(buffer, 0, chunk, 0, count);
        return chunk;
    }
}
