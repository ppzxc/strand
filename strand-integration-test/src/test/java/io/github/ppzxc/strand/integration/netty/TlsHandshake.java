package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLContext;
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
final class TlsHandshake {
    private TlsHandshake() {}

    static SSLEngine handshakeClient(final SSLContext context, final BoundaryChannel channel, final String protocol)
            throws IOException {
        final SSLEngine engine = context.createSSLEngine("localhost", 0);
        engine.setUseClientMode(true);
        engine.setEnabledProtocols(new String[] {protocol});
        engine.beginHandshake();
        final int packetSize = engine.getSession().getPacketBufferSize();
        final ByteBuffer incoming = ByteBuffer.allocate(packetSize * 2);
        final ByteBuffer outgoing = ByteBuffer.allocate(packetSize * 2);
        final ByteBuffer application = ByteBuffer.allocate(engine.getSession().getApplicationBufferSize() * 2);
        final ByteBuffer empty = ByteBuffer.allocate(0);
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
            oneStep(engine, channel, incoming, outgoing, application, empty, deadline);
        }
        return engine;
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
            wrapHandshake(engine, channel, outgoing, empty);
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
            final SSLEngine engine, final BoundaryChannel channel, final ByteBuffer outgoing, final ByteBuffer empty)
            throws IOException {
        outgoing.clear();
        engine.wrap(empty, outgoing);
        outgoing.flip();
        while (outgoing.hasRemaining()) {
            if (channel.writeAttempt(outgoing) == 0) {
                LockSupport.parkNanos(100_000L);
            }
        }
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
        engine.unwrap(incoming, application);
        incoming.compact();
        if (bytesRead == 0) {
            LockSupport.parkNanos(100_000L);
        }
    }
}
