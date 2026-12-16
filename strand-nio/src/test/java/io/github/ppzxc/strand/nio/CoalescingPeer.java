package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.nio.internal.NioTestMessages;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class CoalescingPeer implements AutoCloseable {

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
        try (Socket accepted = listener.accept();
                InputStream input = accepted.getInputStream();
                OutputStream out = accepted.getOutputStream()) {
            socket.set(accepted);
            final Endpoint endpoint = Endpoint.server(EndpointConfig.defaults());

            endpoint.request(requestType, new byte[0]);
            final byte[] buffer = new byte[4096];
            final ByteArrayOutputStream burst = new ByteArrayOutputStream();
            for (int count = input.read(buffer); count >= 0; count = input.read(buffer)) {
                NioTestMessages.deliver(endpoint, buffer, count);
                NioTestMessages.drainEvents(endpoint);
                burst.reset();
                for (EndpointOutput output = endpoint.nextOutput(); output != null; output = endpoint.nextOutput()) {
                    burst.write(output.bytes());
                    endpoint.outputProgress(output.id(), output.length());
                }
                if (burst.size() > 0) {
                    out.write(burst.toByteArray());
                    out.flush();
                }
            }
        } catch (IOException e) {
            if (!listener.isClosed() && (socket.get() == null || !socket.get().isClosed())) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Override
    public void close() throws IOException {
        listener.close();
        if (socket.get() != null) {
            socket.get().close();
        }
    }
}
