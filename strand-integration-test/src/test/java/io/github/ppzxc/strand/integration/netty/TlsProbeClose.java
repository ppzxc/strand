package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "The TLS probe must call JDK SSLEngine and Netty APIs to drive and inspect the handshake.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class TlsProbeClose {
    private TlsProbeClose() {}

    static void sendCloseNotify(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer outgoing,
            final AtomicReference<ChannelFuture> output)
            throws IOException {
        engine.closeOutbound();
        outgoing.clear();
        final SSLEngineResult closing = engine.wrap(ByteBuffer.allocate(0), outgoing);
        if (closing.getStatus() != SSLEngineResult.Status.CLOSED) {
            throw new IllegalStateException(closing.toString());
        }
        outgoing.flip();
        final ByteBuf closeNotify = Unpooled.directBuffer(outgoing.remaining());
        closeNotify.writeBytes(outgoing);
        output.set(TlsProbeSend.requireProgressChannel(channel).send(closeNotify));
        if (!output.get().isDone() || !output.get().isSuccess()) {
            throw new IllegalStateException("close notify still pending");
        }
    }

    static void awaitInboundClose(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer application,
            final long deadline)
            throws IOException {
        while (!engine.isInboundDone()) {
            readCloseRecord(engine, channel, incoming, application, deadline);
        }
    }

    private static void readCloseRecord(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer application,
            final long deadline)
            throws IOException {
        if (System.nanoTime() > deadline) {
            throw new IllegalStateException("TLS close timed out");
        }
        final int bytesRead = channel.readAttempt(incoming);
        if (bytesRead < 0) {
            throw new IllegalStateException("socket closed before TLS close notify");
        }
        incoming.flip();
        final SSLEngineResult unwrapped = engine.unwrap(incoming, application);
        incoming.compact();
        if (rejectedCloseStatus(unwrapped.getStatus())) {
            throw new IllegalStateException(unwrapped.toString());
        }
        if (bytesRead == 0) {
            LockSupport.parkNanos(100_000L);
        }
    }

    private static boolean rejectedCloseStatus(final SSLEngineResult.Status status) {
        return status != SSLEngineResult.Status.OK
                && status != SSLEngineResult.Status.CLOSED
                && status != SSLEngineResult.Status.BUFFER_UNDERFLOW;
    }
}
