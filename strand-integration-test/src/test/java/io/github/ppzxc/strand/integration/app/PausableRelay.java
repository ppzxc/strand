package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;

@NullMarked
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
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "Accepted and upstream sockets transfer to pump threads and stay tracked for relay shutdown.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("TryWithResourcesVariable")
    @PolicyException(
            rule = "TryWithResourcesVariable",
            reason =
                    "Java 8 requires declared try-with-resources variables; Error Prone's reference form requires Java 9.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void pump(final Direction direction, final Socket from, final Socket destinationSocket) {
        final Thread thread = new Thread(
                () -> {
                    final byte[] buffer = new byte[2048];
                    try (Socket source = from;
                            Socket target = destinationSocket) {
                        final InputStream input = source.getInputStream();
                        final OutputStream out = target.getOutputStream();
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
                    }
                },
                direction.threadName);
        thread.setDaemon(true);
        thread.start();
    }

    private static void closeQuietly(final Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            LOGGER.log(Level.FINE, "relay socket was already closed", ignored);
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "This method closes every tracked socket and tolerates sockets already closed by pump threads.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    public void close() throws IOException {
        server.close();
        for (final Socket socket : sockets) {
            closeQuietly(socket);
        }
    }
}
