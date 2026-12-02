package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TlsProbeRun {
    private TlsProbeRun() {}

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
    static TlsProbe.Result exchange(
            final byte[] message,
            final boolean outbound,
            final byte @Nullable [] reset,
            final boolean @Nullable ... flags)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SSLContext context = TlsProbeKeys.context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = TlsProbeKeys.createServerSocket(context)) {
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
                            .submit(() -> TlsProbeSend.requireProgressChannel(channel).progress().stream()
                                    .mapToInt(Integer::intValue)
                                    .sum())
                            .sync()
                            .getNow();
                }
                return new TlsProbe.Result(counts[0], counts[1], received.get(10, TimeUnit.SECONDS));
            } finally {
                channel.close().sync();
                if (flags != null) {
                    channel.eventLoop().submit(() -> {}).sync();
                    flags[3] = !channel.isOpen()
                            && channel.eventLoop()
                                            .submit(() -> TlsProbeSend.requireProgressChannel(channel)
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

    @SuppressWarnings("PMD.UseDiamondOperator")
    @PolicyException(
            rule = "PMD.UseDiamondOperator",
            reason = "Java 8 rejects diamond syntax when creating an anonymous class.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int[] pressure(final boolean outbound)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SSLContext context = TlsProbeKeys.context();
        final ExecutorService serverThread = Executors.newSingleThreadExecutor();
        final CountDownLatch release = new CountDownLatch(1);
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (SSLServerSocket server = TlsProbeKeys.createServerSocket(context)) {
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
        TlsProbeHandshake.handshake(engine, channel, incoming, outgoing, application, empty, deadline);
        final int[] sent;
        if (message == null) {
            sent = TlsProbeSend.sendEmptyApplicationData(engine, channel, outgoing, output);
        } else if (reset != null) {
            sent = TlsProbeSend.sendPartialMessageAndReset(engine, channel, outgoing, message, reset, output);
        } else {
            sent = TlsProbeSend.sendMessage(
                    engine, channel, incoming, outgoing, application, message, output, flags, deadline);
        }
        return sent;
    }
}
