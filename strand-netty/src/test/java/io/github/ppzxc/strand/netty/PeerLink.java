package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

final class PeerLink implements AutoCloseable {
    private final Endpoint peer;
    private final Socket socket;
    private final AtomicBoolean connectionEnded = new AtomicBoolean();
    private final ReentrantLock lock = new ReentrantLock();
    private final PeerEventLog log = new PeerEventLog(lock);
    private final PeerPump pump;

    PeerLink(final Endpoint peer, final Socket socket) {
        this.peer = peer;
        this.socket = socket;
        this.pump = new PeerPump(peer, socket, lock, log, connectionEnded);
        final Thread thread = new Thread(pump::readLoop, "peer-link");
        thread.setDaemon(true);
        thread.start();
    }

    void writeRaw(final byte[] bytes) throws IOException {
        lock.lock();
        try {
            final OutputStream out = socket.getOutputStream();
            out.write(bytes);
            out.flush();
        } finally {
            lock.unlock();
        }
    }

    List<Event> events() {
        return log.events();
    }

    List<Long> requestStreams() {
        return log.requestStreams();
    }

    List<long[]> resets() {
        return log.resets();
    }

    boolean ended() {
        return connectionEnded.get();
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException e) {
            connectionEnded.set(true);
        }
    }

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
            log.appendEvents(EndpointFeed.drain(peer));
            detached = collected.toByteArray();
        } finally {
            lock.unlock();
        }
        return detached;
    }

    void run(final Consumer<Endpoint> action) {
        lock.lock();
        try {
            action.accept(peer);
            pump.flush();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        disconnect();
    }
}
