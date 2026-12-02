package io.github.ppzxc.strand.netty.internal;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Moves application data through a TLS engine and channel.
@NullMarked
public final class TlsPipe {
    private static final ByteBuffer NOTHING = ByteBuffer.allocate(0);

    private final SSLEngine engine;
    private final WriteSink sink;
    private final ByteBufAllocator allocator;
    private final int packetSize;
    private final ByteBuffer netIn;
    private ByteBuffer appBuffer;
    private final Queue<ByteBuf> outQueue = new ArrayDeque<>(2);

    private @Nullable ByteBuf dataOut;
    private @Nullable ByteBuf controlOut;
    private final Queue<byte[]> readyPlain = new ArrayDeque<>();
    private final boolean requireAlpn;
    private boolean handshakeDone;
    private boolean peerEndedState;
    private boolean closeNotified;

    /// Writes encrypted bytes to the transport.
    @FunctionalInterface
    public interface WriteSink {
        int write(ByteBuffer bytes) throws IOException;
    }

    public TlsPipe(final SSLEngine engine, final TlsSizes sizes, final ByteBufAllocator allocator, final WriteSink sink)
            throws SSLException {
        this(engine, sizes, allocator, sink, true);
    }

    @SuppressFBWarnings(
            value = "EI_EXPOSE_REP2",
            justification =
                    "ConnectionEngine transfers this connection's engine and channel write sink to its private TLS pipe; neither reference is returned.")
    @PolicyException(
            rule = "EI_EXPOSE_REP2",
            reason =
                    "ConnectionEngine transfers this connection's engine and channel write sink to its private TLS pipe; neither reference is returned.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public TlsPipe(
            final SSLEngine engine,
            final TlsSizes sizes,
            final ByteBufAllocator allocator,
            final WriteSink sink,
            final boolean requireAlpn)
            throws SSLException {
        this.requireAlpn = requireAlpn;
        this.engine = engine;
        this.sink = sink;
        this.allocator = allocator;
        this.packetSize = sizes.packetBufferSize();
        this.netIn = ByteBuffer.allocate(2 * packetSize);
        this.netIn.flip();
        this.appBuffer = ByteBuffer.allocate(sizes.applicationBufferSize());
        engine.beginHandshake();
    }

    private SSLSession session() {
        return engine.getSession();
    }

    private HandshakeStatus engineHandshakeStatus() {
        return engine.getHandshakeStatus();
    }

    private Runnable delegatedTask() {
        return engine.getDelegatedTask();
    }

    private static HandshakeStatus resultHandshakeStatus(final SSLEngineResult result) {
        return result.getHandshakeStatus();
    }

    private static SSLEngineResult.Status resultStatus(final SSLEngineResult result) {
        return result.getStatus();
    }

    public boolean handshakeComplete() {
        return handshakeDone;
    }

    public boolean canAcceptRead() {
        return netIn.remaining() <= packetSize;
    }

    public boolean peerEnded() {
        return peerEndedState;
    }

    public void feed(final byte[] cipher) throws IOException {
        netIn.compact();
        if (cipher.length > netIn.remaining()) {
            netIn.flip();
            throw new IOException("암호문 조각이 받는 암호문 공간을 넘는다: " + cipher.length);
        }
        netIn.put(cipher);
        netIn.flip();
        pump();
    }

    public byte @Nullable [] pollPlain() {
        return readyPlain.poll();
    }

    public int writePlain(final byte[] bytes, final int offset, final int length) throws IOException {
        pump();
        int consumed = 0;
        if (handshakeDone && dataOut == null && length > 0) {
            final ByteBuf slot = allocator.directBuffer(packetSize, packetSize);
            final SSLEngineResult result;
            try {
                result = engine.wrap(ByteBuffer.wrap(bytes, offset, length), slot.nioBuffer(0, packetSize));
            } catch (SSLException | RuntimeException e) {
                slot.release();
                throw e;
            }
            slot.writerIndex(result.bytesProduced());
            dataOut = slot;
            outQueue.add(slot);
            afterResult(result);
            flush();
            consumed = result.bytesConsumed();
        }
        return consumed;
    }

    public Object peerPrincipalOr(final Object fallback) {
        Optional<Object> principal;
        try {
            principal = Optional.of(session().getPeerPrincipal());
        } catch (SSLException e) {
            principal = Optional.empty();
        }
        return principal.orElse(fallback);
    }

    public boolean pendingOutput() {
        return !outQueue.isEmpty();
    }

    public void pump() throws IOException {
        boolean progress;
        do {
            flush();
            progress = false;
            switch (engineHandshakeStatus()) {
                case NEED_TASK:
                    runTasks();
                    progress = true;
                    break;
                case NEED_WRAP:
                    progress = wrapControl();
                    break;
                default:
                    break;
            }
            progress |= unwrapBuffered();
            requireNoRenegotiation();
        } while (progress);
        flush();
    }

    private void runTasks() {
        Runnable task = delegatedTask();
        while (task != null) {
            task.run();
            task = delegatedTask();
        }
    }

    private boolean wrapControl() throws SSLException {
        boolean progress = false;
        if (controlOut == null) {
            final ByteBuf slot = allocator.directBuffer(packetSize, packetSize);
            final SSLEngineResult result;
            try {
                result = engine.wrap(NOTHING, slot.nioBuffer(0, packetSize));
            } catch (SSLException | RuntimeException e) {
                slot.release();
                throw e;
            }
            slot.writerIndex(result.bytesProduced());
            controlOut = slot;
            outQueue.add(slot);
            afterResult(result);
            progress = result.bytesProduced() > 0 || resultHandshakeStatus(result) != HandshakeStatus.NEED_WRAP;
        }
        return progress;
    }

    private boolean unwrapBuffered() throws SSLException {
        boolean progress = false;
        boolean finished = false;
        while (netIn.hasRemaining() && !finished) {
            if (peerEndedState) {
                netIn.position(netIn.limit());
                finished = true;
                continue;
            }
            final HandshakeStatus status = engineHandshakeStatus();
            if (status == HandshakeStatus.NEED_WRAP || status == HandshakeStatus.NEED_TASK) {
                finished = true;
                continue;
            }
            appBuffer.clear();
            final SSLEngineResult result;
            try {
                result = engine.unwrap(netIn, appBuffer);
            } finally {
                appBuffer.flip();
            }
            if (appBuffer.hasRemaining()) {
                final byte[] plain = new byte[appBuffer.remaining()];
                appBuffer.get(plain);
                readyPlain.add(plain);
            }
            afterResult(result);
            switch (resultStatus(result)) {
                case BUFFER_UNDERFLOW:
                    finished = true;
                    break;
                case BUFFER_OVERFLOW:
                    appBuffer = ByteBuffer.allocate(session().getApplicationBufferSize());
                    break;
                case CLOSED:
                    peerEndedState = true;
                    progress = true;
                    finished = true;
                    break;
                default:
                    if (result.bytesConsumed() == 0) {
                        finished = true;
                    } else {
                        progress = true;
                    }
                    break;
            }
        }
        return progress;
    }

    private void afterResult(final SSLEngineResult result) throws SSLException {
        if (!handshakeDone && resultHandshakeStatus(result) == HandshakeStatus.FINISHED) {
            handshakeDone = true;
            final String protocol = TlsEngines.negotiatedProtocol(engine);
            if (requireAlpn && !Objects.equals(protocol, TlsEngines.ALPN_IDENTIFIER)) {
                throw new SSLException("ALPN 식별자 " + TlsEngines.ALPN_IDENTIFIER + "가 협상되지 않았다");
            }
        }
    }

    private void requireNoRenegotiation() throws SSLException {
        if (handshakeDone
                && engineHandshakeStatus() != HandshakeStatus.NOT_HANDSHAKING
                && !Objects.equals(session().getProtocol(), "TLSv1.3")
                && !closeNotified
                && !peerEndedState) {
            throw new SSLException("TLS 재협상은 허용하지 않는다");
        }
    }

    @SuppressWarnings({"ReferenceEquality", "PMD.CompareObjectsWithEquals"})
    @PolicyException(
            rule = "ReferenceEquality",
            reason =
                    "ByteBuf identity distinguishes the data and control output slots so the matching slot is released exactly once.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "ByteBuf identity distinguishes data and control slots so the correct buffer is released.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void flush() throws IOException {
        ByteBuf head = outQueue.peek();
        while (head != null) {
            while (head.isReadable()) {
                final int accepted = sink.write(head.nioBuffer());
                if (accepted == 0) {
                    return;
                }
                head.skipBytes(accepted);
            }
            outQueue.poll();
            if (head == dataOut) {
                dataOut = null;
            } else {
                controlOut = null;
            }
            head.release();
            head = outQueue.peek();
        }
    }

    @SuppressWarnings("EmptyCatch")
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "TLS close output is best effort after shutdown begins; later write failures cannot restore the output stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void shutdownOutput() {
        try {
            closeNotified = true;
            engine.closeOutbound();
            pump();
        } catch (IOException | RuntimeException ignored) {
        }
    }

    public void release() {
        ByteBuf head = outQueue.poll();
        while (head != null) {
            head.release();
            head = outQueue.poll();
        }
        dataOut = null;
        controlOut = null;
    }
}
