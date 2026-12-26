package io.github.ppzxc.strand.nio.internal;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;

public final class TlsPassage extends TlsPump implements Passage {
    public TlsPassage(final Passage transport, final SSLEngine engine, final TlsSizes sizes) throws SSLException {
        super(transport, engine, sizes);
        engine.beginHandshake();
    }

    public boolean handshakeComplete() {
        return handshakeDone;
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        pump();
        Inbound inbound = waitForRead ? nextReady() : null;
        if (inbound == null && waitForRead && (peerEnded || transportEnded)) {
            inbound = Inbound.end();
        }
        if (inbound == null) {
            inbound = waitInbound(timeoutMs, waitForRead, waitForWrite);
        }
        return inbound;
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        pump();
        if (failure != null) {
            throw new OutputFailedException(failure);
        }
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
            if (peerEnded && resultStatus(result) == SSLEngineResult.Status.CLOSED) {
                throw new OutputFailedException(new EOFException("상대가 연결을 끊었다"));
            }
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

    public List<Certificate> peerCertificates() {
        List<Certificate> certificates;
        try {
            certificates = Arrays.asList(session().getPeerCertificates());
        } catch (SSLPeerUnverifiedException e) {
            certificates = Collections.emptyList();
        }
        return certificates;
    }

    @Override
    public boolean pendingOutput() {
        return !outQueue.isEmpty();
    }

    @Override
    public void wakeup() {
        transport.wakeup();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @Override
    public void shutdownOutput() {
        try {
            closeNotified = true;
            engine.closeOutbound();
            pump();
        } catch (IOException | RuntimeException ignored) {
            IgnoredFailure.acknowledge();
        }
        transport.shutdownOutput();
    }

    @Override
    public void close() {
        transport.close();
    }
}
