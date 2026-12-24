package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.OwnedResource;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

final class PausableRelay implements AutoCloseable {
    static final Logger LOGGER = Logger.getLogger(PausableRelay.class.getName());

    private final ServerSocket listener = new ServerSocket();
    private final InetSocketAddress targetAddress;
    private final List<Socket> sockets = new ArrayList<>();
    private final ReentrantLock socketsLock = new ReentrantLock();
    private final AtomicBoolean paused = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    PausableRelay(final int targetPort) throws IOException {
        this.targetAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), targetPort);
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

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    private void acceptLoop() {
        try {
            while (!closed.get()) {
                final Socket client = listener.accept();
                final Socket server = new Socket();
                try (OwnedResource<Socket> serverOwner = OwnedResource.own(server, PausableRelay::closeQuietly);
                        OwnedResource<Socket> clientOwner = OwnedResource.own(client, PausableRelay::closeQuietly)) {
                    server.connect(targetAddress);
                    client.setTcpNoDelay(true);
                    server.setTcpNoDelay(true);
                    socketsLock.lock();
                    try {
                        sockets.add(client);
                        sockets.add(server);
                    } finally {
                        socketsLock.unlock();
                    }
                    pump(client, server, true);
                    pump(server, client, false);
                    clientOwner.transfer();
                    serverOwner.transfer();
                }
            }
        } catch (IOException e) {
            final Level level = closed.get() ? Level.FINE : Level.WARNING;
            LOGGER.log(level, "relay accept loop ended", e);
        }
    }

    private void pump(final Socket from, final Socket destinationSocket, final boolean upstream) {
        final Thread thread = new Thread(
                () -> {
                    final byte[] buffer = new byte[4096];
                    try (OwnedResource<Socket> source = OwnedResource.own(from);
                            OwnedResource<Socket> target = OwnedResource.own(destinationSocket)) {
                        final InputStream input = source.resource().getInputStream();
                        final OutputStream out = target.resource().getOutputStream();
                        for (; ; ) {
                            while (upstream && paused.get() && !closed.get()) {
                                Thread.sleep(2);
                            }
                            final int count = input.read(buffer);
                            if (count < 0) {
                                break;
                            }
                            out.write(buffer, 0, count);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IOException e) {
                        LOGGER.log(Level.FINE, "relay socket closed", e);
                    }
                },
                upstream ? "relay-up" : "relay-down");
        thread.setDaemon(true);
        thread.start();
    }

    void killConnections() {
        socketsLock.lock();
        try {
            sockets.forEach(PausableRelay::closeQuietly);
        } finally {
            socketsLock.unlock();
        }
    }

    void resetConnections() {
        socketsLock.lock();
        try {
            sockets.forEach(socket -> {
                try {
                    socket.setSoLinger(true, 0);
                } catch (IOException e) {
                    LOGGER.log(Level.FINE, "cannot reset relay socket", e);
                }
                closeQuietly(socket);
            });
        } finally {
            socketsLock.unlock();
        }
    }

    private static void closeQuietly(final Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "relay socket already closed", e);
        }
    }

    @Override
    public void close() {
        closed.set(true);
        killConnections();
        try {
            listener.close();
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "relay listener already closed", e);
        }
    }
}
