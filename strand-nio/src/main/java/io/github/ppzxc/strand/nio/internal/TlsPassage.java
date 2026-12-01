package io.github.ppzxc.strand.nio.internal;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Implements TLS over a transport passage. */
@NullMarked
public final class TlsPassage implements Passage {
    private final Passage transport;
    private final SSLEngine engine;
    private final ByteBuffer netIn;
    private final ByteBuffer dataOut;
    private final ByteBuffer controlOut;

    private final Deque<ByteBuffer> outQueue = new ArrayDeque<>(2);

    private final Deque<byte[]> readyPlain = new ArrayDeque<>();
    private ByteBuffer appBuffer;
    private boolean handshakeDone;
    private boolean peerEnded;
    private boolean transportEnded;
    private boolean closeNotified;

    @SuppressFBWarnings(
            value = "EI_EXPOSE_REP2",
            justification =
                    "PassageFactory transfers this connection's transport and engine to its private TLS wrapper, which never returns either reference.")
    @PolicyException(
            rule = "EI_EXPOSE_REP2",
            reason =
                    "PassageFactory transfers this connection's transport and engine to its private TLS wrapper, which never returns either reference.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public TlsPassage(final Passage transport, final SSLEngine engine, final TlsSizes sizes) throws SSLException {
        this.transport = transport;
        this.engine = engine;
        final int packet = sizes.packetBufferSize();
        this.netIn = ByteBuffer.allocate(2 * packet);
        this.netIn.flip();
        this.dataOut = emptyReadMode(packet);
        this.controlOut = emptyReadMode(packet);
        this.appBuffer = ByteBuffer.allocate(sizes.applicationBufferSize());
        engine.beginHandshake();
    }

    private static ByteBuffer emptyReadMode(final int capacity) {
        final ByteBuffer buffer = ByteBuffer.allocate(capacity);
        buffer.flip();
        return buffer;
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

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        pump();
        Inbound inbound = nextReady();
        if (inbound == null && (peerEnded || transportEnded)) {
            inbound = Inbound.end();
        }
        if (inbound == null) {
            final boolean writeBlocked = pendingOutput() || (waitForWrite && !canWrapData());
            if (waitForWrite && !writeBlocked && !waitForRead) {
                inbound = Inbound.none();
            } else if (waitForWrite && !writeBlocked) {
                inbound = transportPoll();
            } else {
                final Inbound received = transport.await(timeoutMs, waitForRead, pendingOutput());
                inbound = accept(received);
            }
        }
        return inbound;
    }

    private Inbound transportPoll() throws IOException {
        return accept(transport.await(0, true, false));
    }

    private Inbound accept(final Inbound received) throws IOException {
        Inbound inbound = Inbound.none();
        switch (received.kind()) {
            case BYTES:
                feed(received.data());
                pump();
                final Inbound ready = nextReady();
                inbound = ready == null ? Inbound.none() : ready;
                break;
            case END:
                transportEnded = true;
                pump();
                final Inbound last = nextReady();
                inbound = last == null ? Inbound.end() : last;
                break;
            default:
                break;
        }
        return inbound;
    }

    private @Nullable Inbound nextReady() {
        final byte[] plain = readyPlain.poll();
        return plain == null ? null : Inbound.bytesOwned(plain);
    }

    private void feed(final byte[] cipher) throws IOException {
        netIn.compact();
        if (cipher.length > netIn.remaining()) {
            netIn.flip();
            throw new IOException("암호문 조각이 받는 암호문 공간을 넘는다: " + cipher.length);
        }
        netIn.put(cipher);
        netIn.flip();
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        pump();
        int consumed = 0;
        if (handshakeDone && canWrapData() && length > 0) {
            dataOut.clear();
            final SSLEngineResult result;
            try {
                result = engine.wrap(ByteBuffer.wrap(bytes, offset, length), dataOut);
            } finally {
                dataOut.flip();
            }
            outQueue.add(dataOut);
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

    @Override
    public boolean pendingOutput() {
        return !outQueue.isEmpty();
    }

    private boolean canWrapData() {
        return handshakeDone && !outQueue.contains(dataOut);
    }

    private void pump() throws IOException {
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
        if (!outQueue.contains(controlOut)) {
            controlOut.clear();
            final SSLEngineResult result;
            try {
                result = engine.wrap(ByteBuffer.allocate(0), controlOut);
            } finally {
                controlOut.flip();
            }
            outQueue.add(controlOut);
            afterResult(result);
            progress = result.bytesProduced() > 0 || resultHandshakeStatus(result) != HandshakeStatus.NEED_WRAP;
        }
        return progress;
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason =
                    "Each decrypted chunk needs its own byte array because appBuffer is reused on the next unwrap iteration.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private boolean unwrapBuffered() throws SSLException {
        boolean progress = false;
        boolean finished = false;
        while (netIn.hasRemaining() && !finished) {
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
                    peerEnded = true;
                    progress = true;
                    finished = true;
                    break;
                default:
                    if (result.bytesConsumed() == 0 && result.bytesProduced() == 0) {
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
            if (!Objects.equals(protocol, TlsEngines.ALPN_IDENTIFIER)) {
                throw new SSLException("ALPN 식별자 " + TlsEngines.ALPN_IDENTIFIER + "가 협상되지 않았다");
            }
        }
    }

    private void requireNoRenegotiation() throws SSLException {
        if (handshakeDone
                && engineHandshakeStatus() != HandshakeStatus.NOT_HANDSHAKING
                && !Objects.equals(session().getProtocol(), "TLSv1.3")
                && !closeNotified
                && !peerEnded) {
            throw new SSLException("TLS 재협상은 허용하지 않는다");
        }
    }

    private void flush() throws IOException {
        ByteBuffer head = outQueue.peek();
        while (head != null) {
            while (head.hasRemaining()) {
                final int accepted =
                        transport.writeBytes(head.array(), head.arrayOffset() + head.position(), head.remaining());
                if (accepted == 0) {
                    return;
                }
                head.position(head.position() + accepted);
            }
            outQueue.poll();
            head = outQueue.peek();
        }
    }

    @Override
    public void wakeup() {
        transport.wakeup();
    }

    @SuppressWarnings("EmptyCatch")
    @PolicyException(
            rule = "EmptyCatch",
            reason = "TLS output shutdown is best effort; transport shutdown must still run after engine failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    public void shutdownOutput() {
        try {
            closeNotified = true;
            engine.closeOutbound();
            pump();
        } catch (IOException | RuntimeException ignored) {

        }
        transport.shutdownOutput();
    }

    @Override
    public void close() {
        transport.close();
    }
}
