package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TlsProbe {
    private TlsProbe() {}

    static final class Result {
        final int plaintextConsumed;
        final int ciphertextWritten;

        final byte[] received;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "The TLS probe creates this received buffer internally, and tests consume the result locally.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Result(final int plaintextConsumed, final int ciphertextWritten, final byte[] received) {
            this.plaintextConsumed = plaintextConsumed;
            this.ciphertextWritten = ciphertextWritten;
            this.received = received;
        }
    }

    static Result exchange(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return exchangeImpl(message, false, null, null);
    }

    static Result exchangeOutbound(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return exchangeImpl(message, true, null, null);
    }

    static Result exchangePartial(final byte[] message, final byte[] reset)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return exchangeImpl(message, true, reset, null);
    }

    static final class CloseResult {
        final int plaintextConsumed;
        final byte[] peerReceived;
        final boolean tlsOpenAfterRead;
        final boolean transportOpen;
        final boolean tlsClosed;
        final boolean transportClosed;

        @SuppressWarnings("PMD.LawOfDemeter")
        @PolicyException(
                rule = "PMD.LawOfDemeter",
                reason =
                        "This test result copies values from the probe's TLS result; no Strand object boundary is crossed.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        CloseResult(final Result result, final boolean... flags) {
            plaintextConsumed = result.plaintextConsumed;
            peerReceived = result.received;
            tlsOpenAfterRead = flags[0];
            transportOpen = flags[1];
            tlsClosed = flags[2];
            transportClosed = flags[3];
        }
    }

    static CloseResult exchangeAndClose(final byte[] message)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final boolean[] flags = new boolean[4];
        final Result result = exchangeImpl(message, true, null, flags);
        return new CloseResult(result, flags);
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test probe calls the JDK SSL socket factory API directly; no Strand object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static SSLServerSocket createServerSocket(final SSLContext context) throws IOException {
        return requireSslServerSocket(
                context.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress()));
    }

    private static SSLServerSocket requireSslServerSocket(final ServerSocket server) throws IOException {
        if (!(server instanceof SSLServerSocket)) {
            server.close();
            throw new IOException("SSL server socket factory returned a non-SSL server socket");
        }
        return (SSLServerSocket) server;
    }

    private static ProgressChannel requireProgressChannel(final BoundaryChannel channel) {
        if (!(channel instanceof ProgressChannel)) {
            throw new IllegalStateException("outbound TLS probe requires a progress channel");
        }
        return (ProgressChannel) channel;
    }

    @SuppressWarnings({"PMD.UseDiamondOperator", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.UseDiamondOperator",
            reason = "Java 8 rejects diamond syntax when creating an anonymous class.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "This test probe drives Netty channels and JDK TLS sockets through their required API calls.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Result exchangeImpl(
            final byte[] message,
            final boolean outbound,
            final byte @Nullable [] reset,
            final boolean @Nullable ... flags)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SSLContext context = context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = createServerSocket(context)) {
            server.setEnabledProtocols(new String[] {"TLSv1.2"});
            final Future<byte[]> received = serverThread.submit(() -> {
                try (SSLSocket peer = (SSLSocket) server.accept()) {
                    peer.setSoTimeout(10_000);
                    final byte[] bytes = new byte[message.length + (reset == null ? 0 : reset.length)];
                    new DataInputStream(peer.getInputStream()).readFully(bytes);
                    if (flags != null && peer.getInputStream().read() != -1) {
                        throw new IllegalStateException("expected TLS close notify");
                    }
                    return bytes;
                }
            });
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(outbound ? ProgressChannel.class : BoundaryChannel.class)
                    .handler(new ChannelInitializer<Channel>() {
                        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
                        @PolicyException(
                                rule = "PMD.UncommentedEmptyMethodBody",
                                reason =
                                        "This callback intentionally has no effect; adding behavior would violate its contract.",
                                approvedBy = "ppzxc (#512)",
                                reviewBy = "2027-02-23")
                        @Override
                        protected void initChannel(Channel channel) {}
                    })
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                    .sync()
                    .channel();
            try {
                final AtomicReference<ChannelFuture> output = outbound ? new AtomicReference<>() : null;
                final int[] counts = channel.eventLoop()
                        .submit(() -> drive(context, channel, message, output, reset, flags))
                        .sync()
                        .getNow();
                if (outbound) {
                    output.get().sync();
                    counts[1] = channel.eventLoop()
                            .submit(() -> requireProgressChannel(channel).progress().stream()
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
                                            .submit(() -> requireProgressChannel(channel)
                                                    .retainedCount())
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

    static SSLContext context() throws IOException, GeneralSecurityException {
        final KeyStore keys = KeyStore.getInstance("PKCS12");
        final char[] password = "strandtest".toCharArray();
        try (InputStream keyStoreStream = TlsProbe.class.getResourceAsStream("/netty/localhost.p12")) {
            keys.load(keyStoreStream, password);
        }
        final KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, password);
        final TrustManagerFactory trustManagers =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keys);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        return context;
    }

    static int[] pressure()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return pressureImpl(false);
    }

    static int[] pressureOutbound()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        return pressureImpl(true);
    }

    @SuppressWarnings("PMD.UseDiamondOperator")
    @PolicyException(
            rule = "PMD.UseDiamondOperator",
            reason = "Java 8 rejects diamond syntax when creating an anonymous class.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int[] pressureImpl(final boolean outbound)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SSLContext context = context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final CountDownLatch release = new CountDownLatch(1);
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = createServerSocket(context)) {
            server.setReceiveBufferSize(4096);
            server.setEnabledProtocols(new String[] {"TLSv1.2"});
            final Future<?> received = serverThread.submit(() -> {
                try (SSLSocket peer = (SSLSocket) server.accept()) {
                    peer.setSoTimeout(10_000);
                    peer.startHandshake();
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("release timed out");
                    }
                }
                return null;
            });
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(outbound ? ProgressChannel.class : BoundaryChannel.class)
                    .option(ChannelOption.SO_SNDBUF, 4096)
                    .handler(new ChannelInitializer<Channel>() {
                        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
                        @PolicyException(
                                rule = "PMD.UncommentedEmptyMethodBody",
                                reason =
                                        "This callback intentionally has no effect; adding behavior would violate its contract.",
                                approvedBy = "ppzxc (#512)",
                                reviewBy = "2027-02-23")
                        @Override
                        protected void initChannel(Channel channel) {}
                    })
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                    .sync()
                    .channel();
            try {
                final int[] result = channel.eventLoop()
                        .submit(() ->
                                drive(context, channel, null, outbound ? new AtomicReference<>() : null, null, null))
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

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The TLS probe must call JDK SSLEngine and Netty APIs to drive and inspect the handshake.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int[] drive(
            final SSLContext context,
            final BoundaryChannel channel,
            final byte @Nullable [] message,
            final @Nullable AtomicReference<ChannelFuture> output,
            final byte @Nullable [] reset,
            final boolean @Nullable ... flags)
            throws IOException {
        final SSLEngine engine = context.createSSLEngine("localhost", 0);
        engine.setUseClientMode(true);
        engine.setEnabledProtocols(new String[] {"TLSv1.2"});
        engine.beginHandshake();
        final ByteBuffer incoming = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer outgoing = ByteBuffer.allocate(engine.getSession().getPacketBufferSize() * 2);
        final ByteBuffer application = ByteBuffer.allocate(engine.getSession().getApplicationBufferSize() * 2);
        final ByteBuffer empty = ByteBuffer.allocate(0);
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        handshake(engine, channel, incoming, outgoing, application, empty, deadline);
        final int[] sent;
        if (message == null) {
            sent = sendEmptyApplicationData(engine, channel, outgoing, output);
        } else if (reset != null) {
            sent = sendPartialMessageAndReset(engine, channel, outgoing, message, reset, output);
        } else {
            sent = sendMessage(engine, channel, incoming, outgoing, application, message, output, flags, deadline);
        }
        return sent;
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
            reason = "The TLS probe must call JDK SSLEngine and Netty APIs to drive and inspect the handshake.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void handshake(
            final SSLEngine engine,
            final BoundaryChannel channel,
            final ByteBuffer incoming,
            final ByteBuffer outgoing,
            final ByteBuffer application,
            final ByteBuffer empty,
            final long deadline)
            throws IOException {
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
                    final SSLEngineResult wrapped = engine.wrap(empty, outgoing);
                    if (wrapped.getStatus() != SSLEngineResult.Status.OK) {
                        throw new IllegalStateException(wrapped.toString());
                    }
                    outgoing.flip();
                    writeFully(channel, outgoing, deadline);
                    break;
                case NEED_UNWRAP:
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
                    break;
                default:
                    throw new IllegalStateException(engine.getHandshakeStatus().toString());
            }
        }
    }

    private static int[] sendEmptyApplicationData(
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
    private static int[] sendPartialMessageAndReset(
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
    private static int[] sendMessage(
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
            final int written = writeFully(channel, outgoing, deadline);
            sent = new int[] {result.bytesConsumed(), written};
        }
        return sent;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The TLS probe must call JDK SSLEngine and Netty APIs to drive and inspect the handshake.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
        engine.closeOutbound();
        outgoing.clear();
        final SSLEngineResult closing = engine.wrap(ByteBuffer.allocate(0), outgoing);
        if (closing.getStatus() != SSLEngineResult.Status.CLOSED) {
            throw new IllegalStateException(closing.toString());
        }
        outgoing.flip();
        final ByteBuf closeNotify = Unpooled.directBuffer(outgoing.remaining());
        closeNotify.writeBytes(outgoing);
        output.set(requireProgressChannel(channel).send(closeNotify));
        if (!output.get().isDone() || !output.get().isSuccess()) {
            throw new IllegalStateException("close notify still pending");
        }
        while (!engine.isInboundDone()) {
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
            if (unwrapped.getStatus() != SSLEngineResult.Status.OK
                    && unwrapped.getStatus() != SSLEngineResult.Status.CLOSED
                    && unwrapped.getStatus() != SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                throw new IllegalStateException(unwrapped.toString());
            }
            if (bytesRead == 0) {
                LockSupport.parkNanos(100_000L);
            }
        }
        flags[2] = engine.isInboundDone() && engine.isOutboundDone();
    }

    private static int writeFully(final BoundaryChannel channel, final ByteBuffer buffer, final long deadline)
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
