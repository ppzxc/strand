package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.NotYetConnectedException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/** Implements a non-blocking passage over a TCP socket. */
@NullMarked
public final class TcpPassage implements Passage {

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "This public constant names the default TCP read-buffer size and its byte unit.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static final int DEFAULT_READ_BUFFER_BYTES = 16 * 1024;

    private final SocketChannel channel;
    private final Selector selector;
    private final SelectionKey key;
    private final ByteBuffer readBuffer;
    private final AtomicBoolean closed = new AtomicBoolean();
    private boolean ended;

    private TcpPassage(
            final SocketChannel channel, final Selector selector, final SelectionKey key, final int readBufferBytes) {
        this.channel = channel;
        this.selector = selector;
        this.key = key;
        this.readBuffer = ByteBuffer.allocateDirect(readBufferBytes);
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name for a TCP passage.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static TcpPassage of(final SocketChannel channel) throws IOException {
        return of(channel, DEFAULT_READ_BUFFER_BYTES);
    }

    @SuppressWarnings({"PMD.ShortMethodName", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name for a TCP passage.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "A selector that fails to register must close and propagate the original passage-creation failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static TcpPassage of(final SocketChannel channel, final int readBufferBytes) throws IOException {
        if (readBufferBytes <= 0) {
            throw new IllegalArgumentException("readBufferBytes는 1 이상이어야 한다: " + readBufferBytes);
        }
        channel.configureBlocking(false);

        final Selector selector = Selector.open();
        try {
            final SelectionKey key = channel.register(selector, 0);
            return new TcpPassage(channel, selector, key, readBufferBytes);
        } catch (IOException | RuntimeException e) {
            closeQuietly(selector);
            throw e;
        }
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        Inbound inbound = waitForRead ? readNow() : Inbound.none();
        if (inbound.kind() == Inbound.Kind.NONE && timeoutMs != 0) {
            inbound = awaitSelected(timeoutMs, waitForRead, waitForWrite);
        }
        return inbound;
    }

    private Inbound awaitSelected(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        Inbound inbound = Inbound.none();
        try {
            final int interest = (waitForRead ? SelectionKey.OP_READ : 0) | (waitForWrite ? SelectionKey.OP_WRITE : 0);
            key.interestOps(interest);
            if (timeoutMs < 0) {
                selector.select();
            } else {
                selector.select(timeoutMs);
            }
            selector.selectedKeys().clear();
            if (closed.get()) {
                throw new IOException("닫힌 통로");
            }
            if (waitForRead) {
                inbound = readNow();
            }
        } catch (ClosedSelectorException | CancelledKeyException e) {
            throw new IOException("닫힌 통로", e);
        }
        return inbound;
    }

    private Inbound readNow() throws IOException {
        final Inbound inbound;
        if (ended) {
            inbound = Inbound.end();
        } else {
            readBuffer.clear();
            final int count = channel.read(readBuffer);
            if (count < 0) {
                ended = true;
                inbound = Inbound.end();
            } else if (count == 0) {
                inbound = Inbound.none();
            } else {
                readBuffer.flip();
                final byte[] bytes = new byte[count];
                readBuffer.get(bytes);
                inbound = Inbound.bytesOwned(bytes);
            }
        }
        return inbound;
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        int written = 0;
        if (length > 0) {
            try {
                written = channel.write(ByteBuffer.wrap(bytes, offset, length));
            } catch (ClosedSelectorException | CancelledKeyException e) {
                throw new IOException("닫힌 통로", e);
            }
        }
        return written;
    }

    @Override
    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "A selector wakeup after close is harmless and has no further recovery action.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason = "A selector wakeup after close is harmless and has no further recovery action.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void wakeup() {
        try {
            selector.wakeup();
        } catch (ClosedSelectorException e) {

        }
    }

    @Override
    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Output shutdown is best effort because close() still releases the transport resources.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason = "Output shutdown is best effort because close() still releases the transport resources.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void shutdownOutput() {
        try {
            channel.shutdownOutput();
        } catch (IOException | NotYetConnectedException e) {

        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        closeQuietly(channel);
        closeQuietly(selector);
    }

    @SuppressWarnings({"EmptyCatch", "PMD.EmptyCatchBlock"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Quiet cleanup must not replace the primary I/O failure that initiated closure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.EmptyCatchBlock",
            reason = "Quiet cleanup must not replace the primary I/O failure that initiated closure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void closeQuietly(final Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException e) {

        }
    }
}
