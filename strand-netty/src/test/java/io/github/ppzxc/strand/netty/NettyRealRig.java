package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyRealRig extends NettyRealRigWork5 {
    static final class ReadinessObserver implements ConnectionParams.PreparationObserver {
        private final CompletableFuture<NettyStrandConnection> readinessFuture;

        ReadinessObserver(final CompletableFuture<NettyStrandConnection> ready) {
            this.readinessFuture = ready;
        }

        @Override
        public void ready(final NettyStrandConnection value) {
            readinessFuture.complete(value);
        }

        @Override
        public void failed(final PreparationFailure failure) {
            readinessFuture.completeExceptionally(failure.cause());
        }
    }

    static final class RecordingChannel extends StrandChannel {
        final AtomicLong consumed = new AtomicLong();
        final AtomicLong stalls = new AtomicLong();

        long consumedBytes() {
            return consumed.get();
        }

        long stallCount() {
            return stalls.get();
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            final int wanted = bytes.remaining();
            final int count = super.writeAttempt(bytes);
            consumed.addAndGet(count);
            if (wanted > 0 && count < wanted) {
                stalls.incrementAndGet();
            }
            return count;
        }
    }

    static final class PausableRelay implements AutoCloseable {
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

        @SuppressWarnings({"PMD.UseTryWithResources", "PMD.AvoidInstantiatingObjectsInLoops"})
        @PolicyException(
                rule = "PMD.UseTryWithResources",
                reason = "Accepted sockets transfer to pump workers and outlive the accept-loop iteration.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "PMD.AvoidInstantiatingObjectsInLoops",
                reason = "Each accepted connection needs a fresh client socket for its relay lifetime.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void acceptLoop() {
            try {
                while (!closed.get()) {
                    final Socket client = listener.accept();
                    final Socket server = new Socket();
                    boolean transferred = false;
                    try {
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
                        transferred = true;
                    } finally {
                        if (!transferred) {
                            closeQuietly(client);
                            closeQuietly(server);
                        }
                    }
                }
            } catch (IOException e) {
                final Level level = closed.get() ? Level.FINE : Level.WARNING;
                LOGGER.log(level, "relay accept loop ended", e);
            }
        }

        @SuppressWarnings("TryWithResourcesVariable")
        @PolicyException(
                rule = "TryWithResourcesVariable",
                reason =
                        "Java 8 requires declared try-with-resources variables; Error Prone's reference form requires Java 9.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void pump(final Socket from, final Socket destinationSocket, final boolean upstream) {
            final Thread thread = new Thread(
                    () -> {
                        final byte[] buffer = new byte[4096];
                        try (Socket source = from;
                                Socket target = destinationSocket) {
                            final InputStream input = source.getInputStream();
                            final OutputStream out = target.getOutputStream();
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

    NettyRealRig(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super();
        boolean started = false;
        try {
            start(tls);
            started = true;
        } finally {
            if (!started) {
                close();
            }
        }
    }
}
