package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TlsProbeSend {
    private TlsProbeSend() {}

    static ProgressChannel requireProgressChannel(final BoundaryChannel channel) {
        if (!(channel instanceof ProgressChannel)) {
            throw new IllegalStateException("outbound TLS probe requires a progress channel");
        }
        return (ProgressChannel) channel;
    }

    static int[] sendEmptyApplicationData(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer outgoing,
            final @Nullable AtomicReference<ChannelFuture> output)
            throws IOException {
        final int[] progress = new int[3];
        final ByteBuffer plaintext = ByteBuffer.allocate(16_384);
        boolean continueSending = true;
        for (int frame = 0; frame < 1024 && continueSending; frame++) {
            continueSending = sendEmptyApplicationDataFrame(engine, channel, plaintext, outgoing, output, progress);
        }
        progress[2] = continueSending ? 0 : 1;
        return progress;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "The TLS probe checks the SSLEngine result status and tracks Netty progress for each empty application-data write.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static boolean sendEmptyApplicationDataFrame(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer plaintext,
            final ByteBuffer outgoing,
            final @Nullable AtomicReference<ChannelFuture> output,
            final int... progress)
            throws IOException {
        plaintext.clear();
        outgoing.clear();
        final SSLEngineResult result = engine.wrap(plaintext, outgoing);
        if (result.getStatus() != SSLEngineResult.Status.OK) {
            throw new IllegalStateException(result.toString());
        }
        progress[0] += result.bytesConsumed();
        outgoing.flip();
        final boolean continueSending;
        if (output != null) {
            continueSending = sendProgressFrame(channel, outgoing, progress);
        } else {
            continueSending = writeRawFrame(channel, outgoing, progress);
        }
        return continueSending;
    }

    private static boolean sendProgressFrame(
            final BoundaryChannel channel, final ByteBuffer outgoing, final int... progress) {
        final ProgressChannel progressChannel = requireProgressChannel(channel);
        final int before =
                progressChannel.progress().stream().mapToInt(Integer::intValue).sum();
        final int length = outgoing.remaining();
        final ByteBuf ciphertext = Unpooled.directBuffer(length);
        ciphertext.writeBytes(outgoing);
        final ChannelFuture write = progressChannel.send(ciphertext);
        final int after =
                progressChannel.progress().stream().mapToInt(Integer::intValue).sum();
        if (after - before > 0 && after - before < length) {
            progress[1]++;
        }
        final boolean continueSending = progressChannel.zeroWrites() == 0;
        if (continueSending && (!write.isDone() || !write.isSuccess())) {
            throw new IllegalStateException("unexpected pending write");
        }
        return continueSending;
    }

    private static boolean writeRawFrame(
            final BoundaryChannel channel, final ByteBuffer outgoing, final int... progress) throws IOException {
        boolean continueSending = true;
        while (outgoing.hasRemaining() && continueSending) {
            final int remaining = outgoing.remaining();
            final int bytesWritten = channel.writeAttempt(outgoing);
            if (bytesWritten == 0) {
                continueSending = false;
            } else if (bytesWritten < remaining) {
                progress[1]++;
            }
        }
        return continueSending;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "The TLS probe must send through the Netty progress channel to test partial writes and reset frames.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int[] sendPartialMessageAndReset(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer outgoing,
            final byte[] message,
            final byte[] reset,
            final @Nullable AtomicReference<ChannelFuture> output)
            throws IOException {
        final ByteBuffer request = ByteBuffer.wrap(message);
        int firstConsumed = 0;
        while (request.hasRemaining()) {
            outgoing.clear();
            final SSLEngineResult result = engine.wrap(request, outgoing);
            if (result.getStatus() != SSLEngineResult.Status.OK || result.bytesConsumed() == 0) {
                throw new IllegalStateException(result.toString());
            }
            if (firstConsumed == 0) {
                firstConsumed = result.bytesConsumed();
            }
            outgoing.flip();
            final ByteBuf ciphertext = Unpooled.directBuffer(outgoing.remaining());
            ciphertext.writeBytes(outgoing);
            output.set(requireProgressChannel(channel).send(ciphertext));
        }
        outgoing.clear();
        final SSLEngineResult result = engine.wrap(ByteBuffer.wrap(reset), outgoing);
        if (result.getStatus() != SSLEngineResult.Status.OK || result.bytesConsumed() != reset.length) {
            throw new IllegalStateException(result.toString());
        }
        outgoing.flip();
        final ByteBuf ciphertext = Unpooled.directBuffer(outgoing.remaining());
        ciphertext.writeBytes(outgoing);
        output.set(requireProgressChannel(channel).send(ciphertext));
        return new int[] {firstConsumed, 0};
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The TLS probe must send through the Netty progress channel and inspect JDK TLS state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int[] sendMessage(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer outgoing,
            final ByteBuffer application,
            final byte[] message,
            final @Nullable AtomicReference<ChannelFuture> output,
            final boolean @Nullable [] flags,
            final long deadline)
            throws IOException {
        outgoing.clear();
        final SSLEngineResult result = engine.wrap(ByteBuffer.wrap(message), outgoing);
        if (result.getStatus() != SSLEngineResult.Status.OK) {
            throw new IllegalStateException(result.toString());
        }
        outgoing.flip();
        final int[] sent;
        if (output != null) {
            final ByteBuf ciphertext = Unpooled.directBuffer(outgoing.remaining());
            ciphertext.writeBytes(outgoing);
            output.set(requireProgressChannel(channel).send(ciphertext));
            if (flags != null) {
                closeAndAwaitNotify(engine, channel, incoming, outgoing, application, output, flags, deadline);
            }
            sent = new int[] {result.bytesConsumed(), 0};
        } else {
            final int written = TlsProbeHandshake.writeFully(channel, outgoing, deadline);
            sent = new int[] {result.bytesConsumed(), written};
        }
        return sent;
    }

    private static void closeAndAwaitNotify(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer outgoing,
            final ByteBuffer application,
            final AtomicReference<ChannelFuture> output,
            final boolean[] flags,
            final long deadline)
            throws IOException {
        flags[0] = !engine.isOutboundDone() && !engine.isInboundDone();
        flags[1] = channel.isOpen();
        TlsProbeClose.sendCloseNotify(engine, channel, outgoing, output);
        TlsProbeClose.awaitInboundClose(engine, channel, incoming, application, deadline);
        flags[2] = engine.isInboundDone() && engine.isOutboundDone();
    }
}
