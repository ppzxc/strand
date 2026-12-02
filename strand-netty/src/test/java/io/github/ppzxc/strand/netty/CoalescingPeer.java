package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class CoalescingPeer implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(CoalescingPeer.class.getName());

    private final ServerSocket listener;
    private final Thread thread;
    private final AtomicReference<@Nullable Socket> socket = new AtomicReference<>();

    CoalescingPeer(final int requestType) throws IOException {
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        thread = new Thread(() -> serve(requestType), "coalescing-peer");
        thread.setDaemon(true);
        thread.start();
    }

    InetSocketAddress address() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort());
    }

    private void serve(final int requestType) {
        try (Socket accepted = listener.accept()) {
            socket.set(accepted);
            final Endpoint endpoint = Endpoint.server(EndpointConfig.defaults());
            endpoint.request(requestType, new byte[0]);
            final InputStream input = accepted.getInputStream();
            final OutputStream out = accepted.getOutputStream();
            final byte[] buffer = new byte[4096];
            for (int count = input.read(buffer); count >= 0; count = input.read(buffer)) {
                EndpointFeed.receive(endpoint, copyPrefix(buffer, count));
                EndpointFeed.drain(endpoint);
                final ByteArrayOutputStream burst = pendingBurst(endpoint);
                if (burst.size() > 0) {
                    out.write(burst.toByteArray());
                    out.flush();
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "coalescing peer socket closed", e);
        }
    }

    private static byte[] copyPrefix(final byte[] buffer, final int count) {
        final byte[] received = new byte[count];
        System.arraycopy(buffer, 0, received, 0, count);
        return received;
    }

    private static ByteArrayOutputStream pendingBurst(final Endpoint endpoint) {
        final ByteArrayOutputStream burst = new ByteArrayOutputStream();
        for (EndpointOutput output = endpoint.nextOutput(); output != null; output = endpoint.nextOutput()) {
            final byte[] bytes = output.bytes();
            burst.write(bytes, 0, bytes.length);
            endpoint.outputProgress(output.id(), output.length());
        }
        return burst;
    }

    @Override
    public void close() throws IOException {
        listener.close();
        closeSocket(socket.getAndSet(null));
    }

    private static void closeSocket(final @Nullable Socket socket) throws IOException {
        if (socket != null) {
            socket.close();
        }
    }
}
