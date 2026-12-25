package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.Nullable;

public final class TlsPipe extends TlsHandshake {
    private static final ByteBuffer NOTHING = ByteBuffer.allocate(0);

    private final TlsStatus status = new TlsStatus(engine);
    private final TlsWork work = new TlsWork();
    private final TlsUnwrap unwrap = new TlsUnwrap();

    @FunctionalInterface
    public interface WriteSink {
        int write(ByteBuffer bytes) throws IOException;
    }

    public TlsPipe(final SSLEngine engine, final TlsSizes sizes, final ByteBufAllocator allocator, final WriteSink sink)
            throws SSLException {
        this(engine, sizes, allocator, sink, true);
    }

    public TlsPipe(
            final SSLEngine engine,
            final TlsSizes sizes,
            final ByteBufAllocator allocator,
            final WriteSink sink,
            final boolean requireAlpn)
            throws SSLException {
        super(engine, sizes, allocator, sink, requireAlpn);
        engine.beginHandshake();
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

    public boolean isInputWaiting() {
        return peerEndedState || !readyPlain.isEmpty();
    }

    public byte @Nullable [] pollPlain() {
        return readyPlain.poll();
    }

    public int writePlain(final byte[] bytes, final int offset, final int length) throws IOException {
        pump();
        int consumed = 0;
        if (handshakeDone && !dataOut.isPresent() && length > 0) {
            consumed = work.wrapPlain(bytes, offset, length);
        }
        return consumed;
    }

    public Object peerPrincipalOr(final Object fallback) {
        Optional<Object> principal;
        try {
            principal = Optional.of(status.session().getPeerPrincipal());
        } catch (SSLException e) {
            principal = Optional.empty();
        }
        return principal.orElse(fallback);
    }

    public List<Certificate> getPeerCertificates() {
        return status.peerCertificates();
    }

    public boolean pendingOutput() {
        return !outQueue.isEmpty();
    }

    public void pump() throws IOException {
        boolean progress;
        do {
            work.flush();
            progress = false;
            switch (status.engineHandshakeStatus()) {
                case NEED_TASK:
                    work.runTasks();
                    progress = true;
                    break;
                case NEED_WRAP:
                    progress = work.wrapControl();
                    break;
                default:
                    break;
            }
            progress |= unwrap.unwrapBuffered();
            work.requireNoRenegotiation();
        } while (progress);
        work.flush();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public void shutdownOutput() {
        try {
            closeNotified = true;
            engine.closeOutbound();
            pump();
        } catch (IOException | RuntimeException ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    public void release() {
        ByteBuf head = outQueue.poll();
        while (head != null) {
            head.release();
            head = outQueue.poll();
        }
        dataOut = Optional.empty();
        controlOut = Optional.empty();
    }

    private static final class TlsStatus {
        private final SSLEngine ssl;

        private TlsStatus(final SSLEngine ssl) {
            this.ssl = ssl;
        }

        private SSLSession session() {
            return ssl.getSession();
        }

        private List<Certificate> peerCertificates() {
            List<Certificate> certificates;
            try {
                certificates = Arrays.asList(session().getPeerCertificates());
            } catch (SSLPeerUnverifiedException e) {
                certificates = Collections.emptyList();
            }
            return certificates;
        }

        private HandshakeStatus engineHandshakeStatus() {
            return ssl.getHandshakeStatus();
        }

        private Runnable delegatedTask() {
            return ssl.getDelegatedTask();
        }

        private static HandshakeStatus resultHandshakeStatus(final SSLEngineResult result) {
            return result.getHandshakeStatus();
        }

        private static SSLEngineResult.Status resultStatus(final SSLEngineResult result) {
            return result.getStatus();
        }
    }

    private final class TlsWork {
        private final ByteBufAllocator buffers;

        private TlsWork() {
            this.buffers = allocator;
        }

        private void runTasks() {
            Runnable task = status.delegatedTask();
            while (task != null) {
                task.run();
                task = status.delegatedTask();
            }
        }

        private int wrapPlain(final byte[] bytes, final int offset, final int length) throws IOException {
            final ByteBuf slot = buffers.directBuffer(packetSize, packetSize);
            final SSLEngineResult result = wrapInto(slot, ByteBuffer.wrap(bytes, offset, length));
            slot.writerIndex(result.bytesProduced());
            dataOut = Optional.of(slot);
            outQueue.add(slot);
            afterResult(result);
            flush();
            return result.bytesConsumed();
        }

        private boolean wrapControl() throws SSLException {
            boolean progress = false;
            if (!controlOut.isPresent()) {
                final ByteBuf slot = buffers.directBuffer(packetSize, packetSize);
                final SSLEngineResult result = wrapInto(slot, NOTHING);
                slot.writerIndex(result.bytesProduced());
                controlOut = Optional.of(slot);
                outQueue.add(slot);
                afterResult(result);
                progress = result.bytesProduced() > 0
                        || TlsStatus.resultHandshakeStatus(result) != HandshakeStatus.NEED_WRAP;
            }
            return progress;
        }

        private SSLEngineResult wrapInto(final ByteBuf slot, final ByteBuffer plain) throws SSLException {
            boolean wrapped = false;
            try {
                final SSLEngineResult result = engine.wrap(plain, slot.nioBuffer(0, packetSize));
                wrapped = true;
                return result;
            } finally {
                if (!wrapped) {
                    slot.release();
                }
            }
        }

        private void afterResult(final SSLEngineResult result) throws SSLException {
            if (!handshakeDone && TlsStatus.resultHandshakeStatus(result) == HandshakeStatus.FINISHED) {
                handshakeDone = true;
                final String protocol = TlsEngines.negotiatedProtocol(engine);
                if (requireAlpn && !Objects.equals(protocol, TlsEngines.ALPN_IDENTIFIER)) {
                    throw new SSLException("ALPN 식별자 " + TlsEngines.ALPN_IDENTIFIER + "가 협상되지 않았다");
                }
            }
        }

        private void requireNoRenegotiation() throws SSLException {
            if (handshakeDone
                    && status.engineHandshakeStatus() != HandshakeStatus.NOT_HANDSHAKING
                    && !Objects.equals(status.session().getProtocol(), "TLSv1.3")
                    && !closeNotified
                    && !peerEndedState) {
                throw new SSLException("TLS 재협상은 허용하지 않는다");
            }
        }

        private void flush() throws IOException {
            ByteBuf head = outQueue.peek();
            while (head != null && writeAll(head)) {
                retire();
                head = outQueue.peek();
            }
        }

        private boolean writeAll(final ByteBuf head) throws IOException {
            boolean blocked = false;
            while (!blocked && head.isReadable()) {
                final int accepted = sink.write(head.nioBuffer());
                blocked = accepted == 0;
                if (!blocked) {
                    head.skipBytes(accepted);
                }
            }
            return !blocked;
        }

        @SuppressWarnings({"ReferenceEquality", "PMD.CompareObjectsWithEquals"})
        private void retire() {
            final ByteBuf removed = outQueue.poll();
            if (removed != null) {
                if (dataOut.isPresent() && removed == dataOut.get()) {
                    dataOut = Optional.empty();
                } else {
                    controlOut = Optional.empty();
                }
                removed.release();
            }
        }
    }

    private final class TlsUnwrap {
        private final SSLEngine ssl;

        private TlsUnwrap() {
            this.ssl = engine;
        }

        private boolean unwrapBuffered() throws SSLException {
            boolean progress = false;
            boolean finished = false;
            while (netIn.hasRemaining() && !finished) {
                if (peerEndedState) {
                    netIn.position(netIn.limit());
                    finished = true;
                } else if (needsOutputFirst(status.engineHandshakeStatus())) {
                    finished = true;
                } else {
                    final SSLEngineResult result = unwrapOnce();
                    if (appBuffer.hasRemaining()) {
                        readyPlain.add(takePlain());
                    }
                    work.afterResult(result);
                    progress |= noteProgress(result);
                    finished = noteFinished(result);
                }
            }
            return progress;
        }

        private boolean needsOutputFirst(final HandshakeStatus handshakeStatus) {
            return handshakeStatus == HandshakeStatus.NEED_WRAP || handshakeStatus == HandshakeStatus.NEED_TASK;
        }

        private SSLEngineResult unwrapOnce() throws SSLException {
            appBuffer.clear();
            try {
                return ssl.unwrap(netIn, appBuffer);
            } finally {
                appBuffer.flip();
            }
        }

        private byte[] takePlain() {
            final byte[] plain = new byte[appBuffer.remaining()];
            appBuffer.get(plain);
            return plain;
        }

        private boolean noteProgress(final SSLEngineResult result) {
            boolean progress = false;
            if (TlsStatus.resultStatus(result) == SSLEngineResult.Status.CLOSED) {
                peerEndedState = true;
                progress = true;
            } else if (TlsStatus.resultStatus(result) == SSLEngineResult.Status.OK && result.bytesConsumed() != 0) {
                progress = true;
            }
            return progress;
        }

        private boolean noteFinished(final SSLEngineResult result) {
            boolean finished = false;
            final SSLEngineResult.Status resultStatus = TlsStatus.resultStatus(result);
            if (resultStatus == SSLEngineResult.Status.BUFFER_UNDERFLOW
                    || resultStatus == SSLEngineResult.Status.CLOSED) {
                finished = true;
            } else if (resultStatus == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                appBuffer = ByteBuffer.allocate(status.session().getApplicationBufferSize());
            } else if (result.bytesConsumed() == 0) {
                finished = true;
            }
            return finished;
        }
    }
}
