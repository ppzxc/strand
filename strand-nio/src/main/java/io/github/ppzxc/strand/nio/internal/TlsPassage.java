package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.NullMarked;

/** Implements TLS over a transport passage. */
@NullMarked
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
        Inbound inbound = nextReady();
        if (inbound == null && (peerEnded || transportEnded)) {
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
        return hasQueuedOutput();
    }

    @Override
    public void wakeup() {
        transport.wakeup();
    }

    @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "TLS output shutdown is best effort; transport shutdown must still run after engine failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "TLS output shutdown is best effort and must still shut the transport down after any engine failure.",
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
