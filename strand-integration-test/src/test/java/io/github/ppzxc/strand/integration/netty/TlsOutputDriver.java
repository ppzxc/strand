package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.ChannelFutureListener;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TlsOutputDriver {
    private final BoundaryChannel channel;
    private final Endpoint endpoint;
    private final SSLEngine engine;
    private final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    private final List<ByteBuf> allocated = new ArrayList<>();
    private final Deque<ByteBuf> ciphertext = new ArrayDeque<>();
    private final List<Integer> plainSizes = new ArrayList<>();
    private final List<Integer> cipherSizes = new ArrayList<>();
    private final int packetSize;
    private final int reservationLimit;
    private @Nullable ByteBuffer plaintext;
    private long plaintextId = -1;
    private int zeroWrites;
    private int partialWrites;
    private int budgetBlockCount;
    private boolean retryScheduled;
    private boolean closeAfterFlush;

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test driver reads the JDK SSLEngine packet size needed to reserve TLS output buffers.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    TlsOutputDriver(
            final BoundaryChannel channel, final Endpoint endpoint, final SSLEngine engine, final int reservedPackets) {
        this.channel = channel;
        this.endpoint = endpoint;
        this.engine = engine;
        this.packetSize = engine.getSession().getPacketBufferSize();
        this.reservationLimit = packetSize * reservedPackets;
        channel.closeFuture().addListener(future -> {
            endpoint.disconnect();
            releaseAll();
        });
    }

    @SuppressWarnings({"SF_SWITCH_FALLTHROUGH", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "SF_SWITCH_FALLTHROUGH",
            reason =
                    "SpotBugs 4.10.5 reports fall-through although NEED_TASK, NEED_WRAP, and NEED_UNWRAP each end with break and default throws; the Java control flow has no case fall-through.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test driver must call JDK SSLEngine and SSLSession methods to perform a TLS handshake.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static SSLEngine handshakeClient(final SSLContext context, final BoundaryChannel channel, final String protocol)
            throws IOException {
        final SSLEngine engine = context.createSSLEngine("localhost", 0);
        engine.setUseClientMode(true);
        engine.setEnabledProtocols(new String[] {protocol});
        engine.beginHandshake();
        final ByteBuffer incoming = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer outgoing = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer application = ByteBuffer.allocate(engine.getSession().getApplicationBufferSize() * 2);
        final ByteBuffer empty = ByteBuffer.allocate(0);
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);

        while (engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("TLS handshake timed out");
            }
            switch (engine.getHandshakeStatus()) {
                case NEED_TASK:
                    for (Runnable task = engine.getDelegatedTask(); task != null; task = engine.getDelegatedTask()) {
                        task.run();
                    }
                    break;
                case NEED_WRAP:
                    outgoing.clear();
                    engine.wrap(empty, outgoing);
                    outgoing.flip();
                    while (outgoing.hasRemaining()) {
                        if (channel.writeAttempt(outgoing) == 0) {
                            LockSupport.parkNanos(100_000L);
                        }
                    }
                    break;
                case NEED_UNWRAP:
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
                    break;
                default:
                    throw new IllegalStateException(engine.getHandshakeStatus().toString());
            }
        }
        return engine;
    }

    void command(final Runnable command) {
        channel.eventLoop().execute(() -> {
            command.run();
            pump();
        });
    }

    void enqueue(final Runnable command) {
        channel.eventLoop().execute(command);
    }

    void enqueuePump() {
        channel.eventLoop().execute(this::pump);
    }

    @SuppressWarnings({"PMD.ExceptionAsFlowControl", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.ExceptionAsFlowControl",
            reason = "An SSLEngine I/O failure makes this test channel unusable, so pump closes it and stops retrying.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test driver inspects the JDK SSLEngineResult returned by wrap to verify TLS progress.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void pump() {
        if (!channel.isOpen()) {
            return;
        }
        try {
            while (true) {
                flushCiphertext();
                final EndpointOutput output = endpoint.nextOutput();
                if (output == null) {
                    plaintext = null;
                    break;
                }
                if (reserved() + packetSize > reservationLimit) {

                    endpoint.outputProgress(output.id(), 0);
                    plainSizes.add(0);
                    budgetBlockCount++;
                    break;
                }
                if (output.id() != plaintextId) {
                    plaintext = ByteBuffer.wrap(output.bytes());
                    plaintextId = output.id();
                }
                final ByteBuf reservation = allocator.directBuffer(packetSize);
                allocated.add(reservation);
                final SSLEngineResult result = engine.wrap(plaintext, reservation.nioBuffer(0, packetSize));
                if (result.getStatus() != SSLEngineResult.Status.OK) {
                    throw new SSLException("unexpected wrap result " + result);
                }
                reservation.writerIndex(result.bytesProduced());
                if (result.bytesProduced() > 0) {
                    ciphertext.addLast(reservation);
                } else {
                    reservation.release();
                }
                endpoint.outputProgress(plaintextId, result.bytesConsumed());
                plainSizes.add(result.bytesConsumed());
            }
            if (!ciphertext.isEmpty() || endpoint.nextOutput() != null) {
                scheduleRetry();
            } else if (closeAfterFlush) {
                channel.close().addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
            }
        } catch (IOException failure) {
            channel.close().addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
        }
    }

    private void flushCiphertext() throws IOException {
        while (!ciphertext.isEmpty()) {
            final ByteBuf head = ciphertext.peekFirst();
            final int count = channel.writeAttempt(head.nioBuffer());
            cipherSizes.add(count);
            if (count == 0) {
                zeroWrites++;
                return;
            }
            if (count < head.readableBytes()) {
                partialWrites++;
            }
            head.skipBytes(count);
            if (!head.isReadable()) {
                ciphertext.removeFirst();
                head.release();
            }
        }
    }

    private int reserved() {
        return ciphertext.size() * packetSize;
    }

    private void scheduleRetry() {
        if (retryScheduled) {
            return;
        }
        retryScheduled = true;
        channel.eventLoop()
                .schedule(
                        () -> {
                            retryScheduled = false;
                            pump();
                        },
                        1,
                        TimeUnit.MILLISECONDS)
                .addListener(future -> {
                    if (!future.isSuccess()) {
                        channel.pipeline().fireExceptionCaught(future.cause());
                    }
                });
    }

    void closeGracefully() {
        channel.eventLoop().execute(() -> {
            try {
                engine.closeOutbound();
                final ByteBuf notify = allocator.directBuffer(packetSize);
                allocated.add(notify);
                final SSLEngineResult result = engine.wrap(ByteBuffer.allocate(0), notify.nioBuffer(0, packetSize));
                notify.writerIndex(result.bytesProduced());
                ciphertext.addLast(notify);
                closeAfterFlush = true;
                pump();
            } catch (SSLException failure) {
                channel.close().addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
            }
        });
    }

    private void releaseAll() {
        for (final ByteBuf buffer : ciphertext) {
            buffer.release();
        }
        ciphertext.clear();
    }

    boolean tlsOutboundOpen() {
        return !engine.isOutboundDone();
    }

    boolean tlsOutboundDone() {
        return engine.isOutboundDone();
    }

    int queuedCiphertextBytes() {
        int bytes = 0;
        for (final ByteBuf buffer : ciphertext) {
            bytes += buffer.readableBytes();
        }
        return bytes;
    }

    List<Integer> plaintextReports() {
        return new ArrayList<>(plainSizes);
    }

    List<Integer> ciphertextWrites() {
        return new ArrayList<>(cipherSizes);
    }

    boolean hasPendingOutput() {
        return endpoint.nextOutput() != null;
    }

    int zeroCiphertextWrites() {
        return zeroWrites;
    }

    int partialCiphertextWrites() {
        return partialWrites;
    }

    int budgetBlocks() {
        return budgetBlockCount;
    }

    boolean allReleased() {
        boolean released = true;
        for (final ByteBuf buffer : allocated) {
            if (buffer.refCnt() != 0) {
                released = false;
                break;
            }
        }
        return released && allocator.metric().usedDirectMemory() == 0;
    }
}
