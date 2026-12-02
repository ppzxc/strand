package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RelayPump {
    private RelayPump() {}

    static void start(
            final Socket from,
            final Socket destination,
            final boolean upstream,
            final AtomicBoolean paused,
            final AtomicBoolean closed) {
        final Thread thread = new Thread(
                () -> pump(from, destination, upstream, paused, closed), upstream ? "relay-up" : "relay-down");
        thread.setDaemon(true);
        thread.start();
    }

    @SuppressWarnings("PMD.UseTryWithResources")
    @PolicyException(
            rule = "PMD.UseTryWithResources",
            reason =
                    "Read errors must be checked before socket cleanup; closing input/output streams first would hide the original open-socket state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void pump(
            final Socket from,
            final Socket destination,
            final boolean upstream,
            final AtomicBoolean paused,
            final AtomicBoolean closed) {
        final byte[] buffer = new byte[4096];
        try {
            final InputStream input = from.getInputStream();
            final OutputStream output = destination.getOutputStream();
            transfer(input, output, buffer, upstream, paused, closed);
        } catch (IOException e) {
            if (!closed.get() && !from.isClosed() && !destination.isClosed()) {
                throw new UncheckedIOException(e);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            closeQuietly(from);
            closeQuietly(destination);
        }
    }

    private static void transfer(
            final InputStream input,
            final OutputStream output,
            final byte[] buffer,
            final boolean upstream,
            final AtomicBoolean paused,
            final AtomicBoolean closed)
            throws IOException, InterruptedException {
        for (; ; ) {
            awaitResume(upstream, paused, closed);
            final int count = input.read(buffer);
            if (count < 0) {
                return;
            }
            output.write(buffer, 0, count);
        }
    }

    private static void awaitResume(final boolean upstream, final AtomicBoolean paused, final AtomicBoolean closed)
            throws InterruptedException {
        while (upstream && paused.get() && !closed.get()) {
            TimeUnit.MILLISECONDS.sleep(2);
        }
    }

    static void closeQuietly(final Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            if (!socket.isClosed()) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
