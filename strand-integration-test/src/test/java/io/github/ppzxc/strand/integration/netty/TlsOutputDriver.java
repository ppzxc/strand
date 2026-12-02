package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFutureListener;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test driver calls JDK SSLEngine and Netty buffer APIs to reserve and wrap TLS output.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class TlsOutputDriver {
    private final BoundaryChannel channel;
    private final Endpoint endpoint;
    private final SSLEngine engine;
    private final Deque<ByteBuf> ciphertext;
    private final TlsOutputBook book;
    private final int packetSize;
    private final int reservationLimit;
    private @Nullable ByteBuffer plaintext;
    private long plaintextId = -1;
    private boolean plaintextDropped;
    private boolean retryScheduled;
    private boolean closeAfterFlush;

    TlsOutputDriver(
            final BoundaryChannel channel,
            final Endpoint endpoint,
            final SSLEngine engine,
            final int reservedPackets,
            final Deque<ByteBuf> ciphertext,
            final TlsOutputBook book) {
        this.channel = channel;
        this.endpoint = endpoint;
        this.engine = engine;
        this.ciphertext = ciphertext;
        this.book = book;
        this.packetSize = engine.getSession().getPacketBufferSize();
        this.reservationLimit = packetSize * reservedPackets;
        channel.closeFuture().addListener(future -> {
            endpoint.disconnect();
            releaseAll();
        });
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

    void pump() {
        if (!channel.isOpen()) {
            return;
        }
        try {
            boolean keepGoing = pumpOne();
            while (keepGoing) {
                keepGoing = pumpOne();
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

    private boolean pumpOne() throws IOException {
        flushCiphertext();
        final EndpointOutput output = endpoint.nextOutput();
        final boolean keepGoing;
        if (output == null) {
            plaintextDropped = true;
            keepGoing = false;
        } else if (ciphertext.size() * packetSize + packetSize > reservationLimit) {
            endpoint.outputProgress(output.id(), 0);
            book.notePlain(0);
            book.noteBudgetBlock();
            keepGoing = false;
        } else {
            if (output.id() != plaintextId) {
                plaintext = ByteBuffer.wrap(output.bytes());
                plaintextId = output.id();
                plaintextDropped = false;
            }
            final ByteBuf reservation = book.allocate(packetSize);
            final SSLEngineResult result = engine.wrap(plainBytes(), reservation.nioBuffer(0, packetSize));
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
            book.notePlain(result.bytesConsumed());
            keepGoing = true;
        }
        return keepGoing;
    }

    private @Nullable ByteBuffer plainBytes() {
        if (!plaintextDropped) {
            return plaintext;
        }
        return null;
    }

    private void flushCiphertext() throws IOException {
        while (!ciphertext.isEmpty()) {
            final ByteBuf head = ciphertext.peekFirst();
            final int count = channel.writeAttempt(head.nioBuffer());
            book.noteCipher(count);
            if (count == 0) {
                return;
            }
            if (count < head.readableBytes()) {
                book.notePartial();
            }
            head.skipBytes(count);
            if (!head.isReadable()) {
                ciphertext.removeFirst();
                head.release();
            }
        }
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
                final ByteBuf notify = book.allocate(packetSize);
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
}
