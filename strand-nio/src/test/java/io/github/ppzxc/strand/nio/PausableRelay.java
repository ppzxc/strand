package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class PausableRelay implements AutoCloseable {
    private final ServerSocket listener = new ServerSocket();
    private final int targetPort;
    private final List<Socket> sockets = new ArrayList<>();
    private final ReentrantLock socketsLock = new ReentrantLock();
    private final AtomicBoolean paused = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    PausableRelay(final int targetPort) throws IOException {
        this.targetPort = targetPort;
        listener.setReceiveBufferSize(2048);
        listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        final Thread accept = new Thread(this::acceptLoop, "relay-accept");
        accept.setDaemon(true);
        accept.start();
    }

    int port() {
        return listener.getLocalPort();
    }

    void pause() {
        paused.set(true);
    }

    void resume() {
        paused.set(false);
    }

    @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidInstantiatingObjectsInLoops"})
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The relay transfers both sockets to pump threads, which close them in finally; teardown also closes the socket registry.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason =
                    "Each accepted client needs its own outbound socket; reusing the prior connection would mix concurrent peer sessions.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void acceptLoop() {
        try {
            while (!closed.get()) {
                final Socket client = listener.accept();
                final Socket server = new Socket(InetAddress.getLoopbackAddress(), targetPort);
                client.setTcpNoDelay(true);
                server.setTcpNoDelay(true);
                socketsLock.lock();
                try {
                    sockets.add(client);
                    sockets.add(server);
                } finally {
                    socketsLock.unlock();
                }
                RelayPump.start(client, server, true, paused, closed);
                RelayPump.start(server, client, false, paused, closed);
            }
        } catch (IOException e) {
            if (!closed.get()) {
                throw new UncheckedIOException(e);
            }
        }
    }

    void killConnections() {
        socketsLock.lock();
        try {
            sockets.forEach(RelayPump::closeQuietly);
        } finally {
            socketsLock.unlock();
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "Each socket belongs to the synchronized relay registry and killConnections closes every registered socket.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void resetConnections() {
        socketsLock.lock();
        try {
            for (final Socket socket : sockets) {
                try {
                    socket.setSoLinger(true, 0);
                } catch (IOException e) {
                    if (!socket.isClosed()) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
        } finally {
            socketsLock.unlock();
        }
        killConnections();
    }

    @Override
    public void close() {
        closed.set(true);
        killConnections();
        try {
            listener.close();
        } catch (IOException e) {
            if (!listener.isClosed()) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
