package io.github.ppzxc.strand.test.integration.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

final class PausableRelay implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(PausableRelay.class.getName());

    private final ServerSocket server;
    private final InetSocketAddress target;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicBoolean paused = new AtomicBoolean();

    PausableRelay(final InetSocketAddress target) throws IOException {
        this.target = target;
        this.server = new ServerSocket();
        server.setReceiveBufferSize(4096);
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        final Thread acceptor = new Thread(this::acceptLoop, "relay-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    InetSocketAddress address() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort());
    }

    void pauseClientToServer() {
        paused.set(true);
    }

    private enum Direction {
        CLIENT_TO_SERVER("relay-up"),
        SERVER_TO_CLIENT("relay-down");

        final String threadName;

        Direction(final String threadName) {
            this.threadName = threadName;
        }
    }

    private Socket openUpstream() throws IOException {
        return new Socket(target.getAddress(), target.getPort());
    }

    @SuppressWarnings("PMD.CloseResource")
    private void acceptLoop() {
        try {
            while (!server.isClosed()) {
                final Socket client = server.accept();
                final Socket upstream = openUpstream();
                sockets.add(client);
                sockets.add(upstream);
                pump(Direction.CLIENT_TO_SERVER, client, upstream);
                pump(Direction.SERVER_TO_CLIENT, upstream, client);
            }
        } catch (IOException closed) {
            LOGGER.log(Level.FINE, "relay accept loop stopped", closed);
        }
    }

    private void pump(final Direction direction, final Socket from, final Socket destinationSocket) {
        final Thread thread = new Thread(
                () -> {
                    final byte[] buffer = new byte[2048];
                    try {
                        final InputStream input = from.getInputStream();
                        final OutputStream out = destinationSocket.getOutputStream();
                        while (true) {
                            while (direction == Direction.CLIENT_TO_SERVER && paused.get()) {
                                Thread.sleep(5);
                            }
                            final int read = input.read(buffer);
                            if (read < 0) {
                                break;
                            }
                            out.write(buffer, 0, read);
                            out.flush();
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (IOException ended) {
                        LOGGER.log(Level.FINE, "relay pump stopped", ended);
                    } finally {
                        releaseSockets(destinationSocket, from);
                    }
                },
                direction.threadName);
        thread.setDaemon(true);
        thread.start();
    }

    private static void releaseSockets(final Socket first, final Socket second) {
        closeQuietly(first);
        closeQuietly(second);
    }

    private static void closeQuietly(final Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            LOGGER.log(Level.FINE, "relay socket was already closed", ignored);
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @Override
    public void close() throws IOException {
        server.close();
        for (final Socket socket : sockets) {
            closeQuietly(socket);
        }
    }
}
