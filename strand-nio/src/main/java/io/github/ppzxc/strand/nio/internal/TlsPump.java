package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Objects;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.Nullable;

class TlsPump extends TlsIo {
    @Nullable
    SSLException failure;

    private boolean failureRaised;
    private boolean unwrapProgress;

    TlsPump(final Passage transport, final SSLEngine engine, final TlsSizes sizes) {
        super(transport, engine, sizes);
    }

    final boolean canWrapData() {
        return handshakeDone && !outQueue.contains(dataOut);
    }

    final boolean wrapControl() throws SSLException {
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

    final boolean unwrapBuffered() throws SSLException {
        boolean progress = false;
        boolean finished = false;
        while (netIn.hasRemaining() && !finished) {
            final HandshakeStatus status = engineHandshakeStatus();
            if (peerEnded) {
                netIn.position(netIn.limit());
                finished = true;
            } else if (status == HandshakeStatus.NEED_WRAP || status == HandshakeStatus.NEED_TASK) {
                finished = true;
            } else {
                finished = unwrapOnce();
                progress = progress || unwrapProgress;
            }
        }
        return progress;
    }

    private boolean unwrapOnce() throws SSLException {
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
        boolean finished = false;
        boolean progress = false;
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
        unwrapProgress = progress;
        return finished;
    }

    final void requireNoRenegotiation() throws SSLException {
        if (handshakeDone
                && engineHandshakeStatus() != HandshakeStatus.NOT_HANDSHAKING
                && !Objects.equals(session().getProtocol(), "TLSv1.3")
                && !closeNotified
                && !peerEnded) {
            throw new SSLException("TLS 재협상은 허용하지 않는다");
        }
    }

    final void pump() throws IOException {
        if (failure != null) {
            offerAlert();
            return;
        }
        try {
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
        } catch (SSLException e) {
            failure = e;
            peerEnded = true;
            offerAlert();
            if (readyPlain.isEmpty()) {
                failureRaised = true;
                throw e;
            }
        }
    }

    private void offerAlert() {
        try {
            engine.closeOutbound();
            boolean produced;
            do {
                wrapControl();
                produced = controlOut.hasRemaining();
                flush();
            } while (produced && outQueue.isEmpty());
        } catch (IOException ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    final @Nullable Inbound nextReady() throws SSLException {
        final byte[] plain = readyPlain.poll();
        if (plain == null && failure != null && !failureRaised) {
            failureRaised = true;
            throw failure;
        }
        return plain == null ? null : Inbound.bytesOwned(plain);
    }

    final Inbound accept(final Inbound received) throws IOException {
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

    final Inbound waitInbound(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        final boolean queued = !outQueue.isEmpty();
        final boolean writeBlocked = queued || (waitForWrite && !canWrapData());
        final Inbound inbound;
        if (waitForWrite && !writeBlocked && !waitForRead) {
            inbound = Inbound.none();
        } else if (waitForWrite && !writeBlocked) {
            inbound = accept(transport.await(0, true, false));
        } else {
            final boolean roomForPacket = netIn.remaining() <= netIn.capacity() / 2;
            final Inbound received = transport.await(timeoutMs, waitForRead && roomForPacket, queued);
            inbound = accept(received);
        }
        return inbound;
    }
}
