package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.DataInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

final class TlsProbe {
    static final class Result {
        final int plaintextConsumed;
        final int ciphertextWritten;
        final byte[] received;

        Result(final int plaintextConsumed, final int ciphertextWritten, final byte[] received) {
            this.plaintextConsumed = plaintextConsumed;
            this.ciphertextWritten = ciphertextWritten;
            this.received = received;
        }
    }

    static Result exchange(final byte[] message) throws Exception {
        return exchange(message, false, null, null);
    }

    static Result exchangeOutbound(final byte[] message) throws Exception {
        return exchange(message, true, null, null);
    }

    static Result exchangePartial(final byte[] message, final byte[] reset) throws Exception {
        return exchange(message, true, reset, null);
    }

    static final class CloseResult {
        final int plaintextConsumed;
        final byte[] peerReceived;
        final boolean tlsOpenAfterConsumption;
        final boolean transportOpenAfterConsumption;
        final boolean tlsClosed;
        final boolean transportClosed;

        CloseResult(final Result result, final boolean[] flags) {
            plaintextConsumed = result.plaintextConsumed;
            peerReceived = result.received;
            tlsOpenAfterConsumption = flags[0];
            transportOpenAfterConsumption = flags[1];
            tlsClosed = flags[2];
            transportClosed = flags[3];
        }
    }

    static CloseResult exchangeAndClose(final byte[] message) throws Exception {
        final boolean[] flags = new boolean[4];
        final Result result = exchange(message, true, null, flags);
        return new CloseResult(result, flags);
    }

    private static Result exchange(
            final byte[] message, final boolean outbound, final byte[] reset, final boolean[] flags) throws Exception {
        final SSLContext context = context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = (SSLServerSocket)
                context.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            server.setEnabledProtocols(new String[] {"TLSv1.2"});
            final Future<byte[]> received = serverThread.submit(() -> {
                try (SSLSocket peer = (SSLSocket) server.accept()) {
                    peer.setSoTimeout(10000);
                    final byte[] bytes = new byte[message.length + (reset == null ? 0 : reset.length)];
                    new DataInputStream(peer.getInputStream()).readFully(bytes);
                    if (flags != null && peer.getInputStream().read() != -1)
                        throw new IllegalStateException("expected TLS close notify");
                    return bytes;
                }
            });
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(outbound ? ProgressChannel.class : BoundaryChannel.class)
                    .handler(new ChannelInitializer<Channel>() {
                        @Override
                        protected void initChannel(Channel ch) {}
                    })
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                    .sync()
                    .channel();
            try {
                final java.util.concurrent.atomic.AtomicReference<io.netty.channel.ChannelFuture> output =
                        outbound ? new java.util.concurrent.atomic.AtomicReference<>() : null;
                final int[] counts = channel.eventLoop()
                        .submit(() -> drive(context, channel, message, output, reset, flags))
                        .sync()
                        .getNow();
                if (outbound) {
                    output.get().sync();
                    counts[1] = channel.eventLoop()
                            .submit(() -> ((ProgressChannel) channel)
                                    .progress().stream()
                                            .mapToInt(Integer::intValue)
                                            .sum())
                            .sync()
                            .getNow();
                }
                return new Result(counts[0], counts[1], received.get(10, TimeUnit.SECONDS));
            } finally {
                channel.close().sync();
                if (flags != null) {
                    channel.eventLoop().submit(() -> {}).sync();
                    flags[3] = !channel.isOpen()
                            && channel.eventLoop()
                                            .submit(() -> ((ProgressChannel) channel).retainedCount())
                                            .sync()
                                            .getNow()
                                    == 0;
                }
            }
        } finally {
            group.shutdownGracefully().sync();
            serverThread.shutdownNow();
        }
    }

    static SSLContext context() throws Exception {
        final KeyStore keys = KeyStore.getInstance("PKCS12");
        final char[] password = "strandtest".toCharArray();
        try (InputStream in = TlsProbe.class.getResourceAsStream("/netty/localhost.p12")) {
            keys.load(in, password);
        }
        final KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, password);
        final TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        return context;
    }

    static int[] pressure() throws Exception {
        return pressure(false);
    }

    static int[] pressureOutbound() throws Exception {
        return pressure(true);
    }

    private static int[] pressure(final boolean outbound) throws Exception {
        final SSLContext context = context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = (SSLServerSocket)
                context.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            server.setReceiveBufferSize(4096);
            server.setEnabledProtocols(new String[] {"TLSv1.2"});
            final Future<?> received = serverThread.submit(() -> {
                try (SSLSocket peer = (SSLSocket) server.accept()) {
                    peer.setSoTimeout(10000);
                    peer.startHandshake();
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("release timed out");
                }
                return null;
            });
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(outbound ? ProgressChannel.class : BoundaryChannel.class)
                    .option(io.netty.channel.ChannelOption.SO_SNDBUF, 4096)
                    .handler(new ChannelInitializer<Channel>() {
                        @Override
                        protected void initChannel(Channel ch) {}
                    })
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                    .sync()
                    .channel();
            try {
                final int[] result = channel.eventLoop()
                        .submit(() -> drive(
                                context,
                                channel,
                                null,
                                outbound ? new java.util.concurrent.atomic.AtomicReference<>() : null,
                                null,
                                null))
                        .sync()
                        .getNow();
                release.countDown();
                received.get(10, TimeUnit.SECONDS);
                return result;
            } finally {
                release.countDown();
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
            serverThread.shutdownNow();
        }
    }

    @SuppressWarnings("SF_SWITCH_FALLTHROUGH")
    @PolicyException(
            rule = "SF_SWITCH_FALLTHROUGH",
            reason =
                    "SpotBugs 4.10.5 reports fall-through although NEED_TASK, NEED_WRAP, and NEED_UNWRAP each end with break and default throws; the Java control flow has no case fall-through.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int[] drive(
            final SSLContext context,
            final BoundaryChannel channel,
            final byte[] message,
            final java.util.concurrent.atomic.AtomicReference<io.netty.channel.ChannelFuture> output,
            final byte[] reset,
            final boolean[] flags)
            throws Exception {
        final SSLEngine engine = context.createSSLEngine("localhost", 0);
        engine.setUseClientMode(true);
        engine.setEnabledProtocols(new String[] {"TLSv1.2"});
        engine.beginHandshake();
        final ByteBuffer incoming = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer outgoing = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer application = ByteBuffer.allocate(engine.getSession().getApplicationBufferSize() * 2);
        final ByteBuffer empty = ByteBuffer.allocate(0);
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("TLS handshake timed out");
            switch (engine.getHandshakeStatus()) {
                case NEED_TASK:
                    Runnable task;
                    while ((task = engine.getDelegatedTask()) != null) task.run();
                    break;
                case NEED_WRAP:
                    outgoing.clear();
                    final SSLEngineResult wrapped = engine.wrap(empty, outgoing);
                    if (wrapped.getStatus() != SSLEngineResult.Status.OK)
                        throw new IllegalStateException(wrapped.toString());
                    outgoing.flip();
                    writeFully(channel, outgoing, deadline);
                    break;
                case NEED_UNWRAP:
                    final int n = channel.readAttempt(incoming);
                    if (n < 0) throw new IllegalStateException("peer closed during handshake");
                    incoming.flip();
                    final SSLEngineResult unwrapped = engine.unwrap(incoming, application);
                    incoming.compact();
                    if (unwrapped.getStatus() != SSLEngineResult.Status.OK
                            && unwrapped.getStatus() != SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                        throw new IllegalStateException(unwrapped.toString());
                    }
                    if (n == 0) Thread.yield();
                    break;
                default:
                    throw new IllegalStateException(engine.getHandshakeStatus().toString());
            }
        }
        if (message == null) {
            int consumed = 0;
            int partial = 0;
            final ByteBuffer plaintext = ByteBuffer.allocate(16384);
            for (int frame = 0; frame < 1024; frame++) {
                plaintext.clear();
                outgoing.clear();
                final SSLEngineResult result = engine.wrap(plaintext, outgoing);
                if (result.getStatus() != SSLEngineResult.Status.OK) throw new IllegalStateException(result.toString());
                consumed += result.bytesConsumed();
                outgoing.flip();
                if (output != null) {
                    final ProgressChannel progressChannel = (ProgressChannel) channel;
                    final int before = progressChannel.progress().stream()
                            .mapToInt(Integer::intValue)
                            .sum();
                    final int length = outgoing.remaining();
                    final io.netty.buffer.ByteBuf ciphertext = io.netty.buffer.Unpooled.directBuffer(length);
                    ciphertext.writeBytes(outgoing);
                    final io.netty.channel.ChannelFuture write = progressChannel.send(ciphertext);
                    final int after = progressChannel.progress().stream()
                            .mapToInt(Integer::intValue)
                            .sum();
                    if (after - before > 0 && after - before < length) partial++;
                    if (progressChannel.zeroWrites() > 0) return new int[] {consumed, partial, 1};
                    if (!write.isDone() || !write.isSuccess())
                        throw new IllegalStateException("unexpected pending write");
                    continue;
                }
                while (outgoing.hasRemaining()) {
                    final int remaining = outgoing.remaining();
                    final int n = channel.writeAttempt(outgoing);
                    if (n == 0) return new int[] {consumed, partial, 1};
                    if (n < remaining) partial++;
                }
            }
            return new int[] {consumed, partial, 0};
        }
        if (reset != null) {
            final ByteBuffer request = ByteBuffer.wrap(message);
            int firstConsumed = 0;
            while (request.hasRemaining()) {
                outgoing.clear();
                final SSLEngineResult result = engine.wrap(request, outgoing);
                if (result.getStatus() != SSLEngineResult.Status.OK || result.bytesConsumed() == 0)
                    throw new IllegalStateException(result.toString());
                if (firstConsumed == 0) firstConsumed = result.bytesConsumed();
                outgoing.flip();
                final io.netty.buffer.ByteBuf ciphertext = io.netty.buffer.Unpooled.directBuffer(outgoing.remaining());
                ciphertext.writeBytes(outgoing);
                output.set(((ProgressChannel) channel).send(ciphertext));
            }
            outgoing.clear();
            final SSLEngineResult result = engine.wrap(ByteBuffer.wrap(reset), outgoing);
            if (result.getStatus() != SSLEngineResult.Status.OK || result.bytesConsumed() != reset.length)
                throw new IllegalStateException(result.toString());
            outgoing.flip();
            final io.netty.buffer.ByteBuf ciphertext = io.netty.buffer.Unpooled.directBuffer(outgoing.remaining());
            ciphertext.writeBytes(outgoing);
            output.set(((ProgressChannel) channel).send(ciphertext));
            return new int[] {firstConsumed, 0};
        }
        outgoing.clear();
        final SSLEngineResult result = engine.wrap(ByteBuffer.wrap(message), outgoing);
        if (result.getStatus() != SSLEngineResult.Status.OK) throw new IllegalStateException(result.toString());
        outgoing.flip();
        if (output != null) {
            final io.netty.buffer.ByteBuf ciphertext = io.netty.buffer.Unpooled.directBuffer(outgoing.remaining());
            ciphertext.writeBytes(outgoing);
            output.set(((ProgressChannel) channel).send(ciphertext));
            if (flags != null) {
                flags[0] = !engine.isOutboundDone() && !engine.isInboundDone();
                flags[1] = channel.isOpen();
                engine.closeOutbound();
                outgoing.clear();
                final SSLEngineResult closing = engine.wrap(empty, outgoing);
                if (closing.getStatus() != SSLEngineResult.Status.CLOSED)
                    throw new IllegalStateException(closing.toString());
                outgoing.flip();
                final io.netty.buffer.ByteBuf closeNotify = io.netty.buffer.Unpooled.directBuffer(outgoing.remaining());
                closeNotify.writeBytes(outgoing);
                output.set(((ProgressChannel) channel).send(closeNotify));
                if (!output.get().isDone() || !output.get().isSuccess())
                    throw new IllegalStateException("close notify still pending");
                while (!engine.isInboundDone()) {
                    if (System.nanoTime() > deadline) throw new IllegalStateException("TLS close timed out");
                    final int n = channel.readAttempt(incoming);
                    if (n < 0) throw new IllegalStateException("socket closed before TLS close notify");
                    incoming.flip();
                    final SSLEngineResult unwrapped = engine.unwrap(incoming, application);
                    incoming.compact();
                    if (unwrapped.getStatus() != SSLEngineResult.Status.OK
                            && unwrapped.getStatus() != SSLEngineResult.Status.CLOSED
                            && unwrapped.getStatus() != SSLEngineResult.Status.BUFFER_UNDERFLOW)
                        throw new IllegalStateException(unwrapped.toString());
                    if (n == 0) Thread.yield();
                }
                flags[2] = engine.isInboundDone() && engine.isOutboundDone();
            }
            return new int[] {result.bytesConsumed(), 0};
        }
        final int written = writeFully(channel, outgoing, deadline);
        return new int[] {result.bytesConsumed(), written};
    }

    private static int writeFully(final BoundaryChannel channel, final ByteBuffer buffer, final long deadline)
            throws Exception {
        int count = 0;
        while (buffer.hasRemaining()) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("socket write timed out");
            final int n = channel.writeAttempt(buffer);
            count += n;
            if (n == 0) Thread.yield();
        }
        return count;
    }
}
