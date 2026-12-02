package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test driver must call JDK SSLEngine and SSLSession methods to perform a TLS handshake.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class TlsProbeHandshake {
    private TlsProbeHandshake() {}

    static void handshake(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer outgoing,
            final ByteBuffer application,
            final ByteBuffer empty,
            final long deadline)
            throws IOException {
        while (engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
            oneStep(engine, channel, incoming, outgoing, application, empty, deadline);
        }
    }

    private static void oneStep(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer outgoing,
            final ByteBuffer application,
            final ByteBuffer empty,
            final long deadline)
            throws IOException {
        if (System.nanoTime() > deadline) {
            throw new IllegalStateException("TLS handshake timed out");
        }
        final SSLEngineResult.HandshakeStatus status = engine.getHandshakeStatus();
        if (status == SSLEngineResult.HandshakeStatus.NEED_TASK) {
            runTasks(engine);
        } else if (status == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
            wrapHandshake(engine, channel, outgoing, empty, deadline);
        } else if (status == SSLEngineResult.HandshakeStatus.NEED_UNWRAP) {
            unwrapHandshake(engine, channel, incoming, application);
        } else {
            throw new IllegalStateException(status.toString());
        }
    }

    private static void runTasks(final SSLEngine engine) {
        for (Runnable task = engine.getDelegatedTask(); task != null; task = engine.getDelegatedTask()) {
            task.run();
        }
    }

    private static void wrapHandshake(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer outgoing,
            final ByteBuffer empty,
            final long deadline)
            throws IOException {
        outgoing.clear();
        final SSLEngineResult wrapped = engine.wrap(empty, outgoing);
        if (wrapped.getStatus() != SSLEngineResult.Status.OK) {
            throw new IllegalStateException(wrapped.toString());
        }
        outgoing.flip();
        writeFully(channel, outgoing, deadline);
    }

    private static void unwrapHandshake(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer application)
            throws IOException {
        final int bytesRead = channel.readAttempt(incoming);
        if (bytesRead < 0) {
            throw new IllegalStateException("peer closed during handshake");
        }
        incoming.flip();
        final SSLEngineResult unwrapped = engine.unwrap(incoming, application);
        incoming.compact();
        if (unwrapped.getStatus() != SSLEngineResult.Status.OK
                && unwrapped.getStatus() != SSLEngineResult.Status.BUFFER_UNDERFLOW) {
            throw new IllegalStateException(unwrapped.toString());
        }
        if (bytesRead == 0) {
            LockSupport.parkNanos(100_000L);
        }
    }

    static int writeFully(final BoundaryChannel channel, final ByteBuffer buffer, final long deadline)
            throws IOException {
        int count = 0;
        while (buffer.hasRemaining()) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("socket write timed out");
            }
            final int bytesWritten = channel.writeAttempt(buffer);
            count += bytesWritten;
            if (bytesWritten == 0) {
                LockSupport.parkNanos(100_000L);
            }
        }
        return count;
    }
}
