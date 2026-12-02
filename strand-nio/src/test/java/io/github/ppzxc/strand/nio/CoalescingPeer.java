package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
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

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The accepted socket is already owned by try-with-resources; this local is a non-owning snapshot used to decide whether a read failure should be reported.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
            final Socket current = socket.get();
            if (!listener.isClosed() && (current == null || !current.isClosed())) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "This helper owns and closes the accepted socket stored in its field when the peer is stopped.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    public void close() throws IOException {
        listener.close();
        final Socket current = socket.get();
        if (current != null) {
            current.close();
        }
    }
}
