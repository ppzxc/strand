package io.github.ppzxc.strand.integration.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyOutboundBoundaryTest {
    @Test
    void channelReportsSocketProgressBeforeReleasingOutboundBuffer() throws IOException, InterruptedException {
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final ProgressChannel channel = (ProgressChannel) new Bootstrap()
                    .group(group)
                    .channel(ProgressChannel.class)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                final ByteBuf frame = Unpooled.directBuffer(3).writeBytes(new byte[] {1, 2, 3});
                channel.send(frame).sync();
                final byte[] received = new byte[3];
                new DataInputStream(peer.getInputStream()).readFully(received);
                final List<Integer> progress = channel.progress();
                final List<Integer> reportedRefs = channel.bufferReferenceCountsAtReport();
                final int frameRefs = frame.refCnt();
                channel.eventLoop().submit(() -> channel.withdraw(frame)).sync();
                final int retainedBuffers = channel.eventLoop()
                        .submit(channel::retainedCount)
                        .sync()
                        .getNow();
                assertSoftly(softly -> {
                    softly.assertThat(received).containsExactly(1, 2, 3);
                    softly.assertThat(progress).isEqualTo(Arrays.asList(3));
                    softly.assertThat(reportedRefs).isEqualTo(Arrays.asList(1));
                    softly.assertThat(frameRefs).isZero();
                    softly.assertThat(retainedBuffers).isZero();
                });
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    @Test
    void withdrawsFrameBeforeFirstWriteAfterSocketBackpressure() throws IOException, InterruptedException {
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setReceiveBufferSize(4096);
            final ProgressChannel channel = (ProgressChannel) new Bootstrap()
                    .group(group)
                    .channel(ProgressChannel.class)
                    .option(ChannelOption.SO_SNDBUF, 4096)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                peer.setSoTimeout(10_000);
                final ByteBuf withdrawn = Unpooled.directBuffer(1).writeByte(42);
                final ByteBuf sentinel = Unpooled.directBuffer(1).writeByte(99);
                final int fillerSize = channel.eventLoop()
                        .submit(() -> {
                            final ByteBuffer bytes = ByteBuffer.allocate(65_536);
                            int total = 0;
                            for (int i = 0; i < 1024; i++) {
                                bytes.clear();
                                final int bytesWritten = channel.writeAttempt(bytes);
                                if (bytesWritten == 0) {
                                    channel.send(withdrawn)
                                            .addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
                                    if (channel.zeroWrites() == 0
                                            || !channel.progress().isEmpty()) {
                                        throw new IllegalStateException("target frame did not encounter a zero write");
                                    }
                                    channel.withdraw(withdrawn);
                                    return total;
                                }
                                total += bytesWritten;
                            }
                            throw new IllegalStateException("socket did not saturate");
                        })
                        .sync()
                        .getNow();
                if (fillerSize <= 0) {
                    throw new AssertionError("Expected socket backpressure after a positive filler write");
                }
                final ChannelFuture sentinelWrite = channel.send(sentinel);
                final byte[] actual = new byte[fillerSize];
                new DataInputStream(peer.getInputStream()).readFully(actual);
                final int sentinelByte = peer.getInputStream().read();
                sentinelWrite.sync();
                final int withdrawnRefs = withdrawn.refCnt();
                assertSoftly(softly -> {
                    softly.assertThat(actual).containsOnly((byte) 0);
                    softly.assertThat(sentinelByte).isEqualTo(99);
                    softly.assertThat(withdrawnRefs).isZero();
                });
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    @Test
    void partiallyWrittenRequestFinishesBeforeFollowingReset() throws IOException, InterruptedException {
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setReceiveBufferSize(4096);
            final ProgressChannel channel = (ProgressChannel) new Bootstrap()
                    .group(group)
                    .channel(ProgressChannel.class)
                    .option(ChannelOption.SO_SNDBUF, 4096)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                peer.setSoTimeout(10_000);
                final byte[] payload = new byte[1024 * 1024];
                Arrays.fill(payload, 20, payload.length, (byte) 7);
                ByteBuffer.wrap(payload)
                        .putInt(payload.length - 4)
                        .putShort((short) 0x0101)
                        .put((byte) 0)
                        .put((byte) 0)
                        .putLong(1)
                        .putInt(0);
                final byte[] reset = ByteBuffer.allocate(24)
                        .putInt(20)
                        .putShort((short) 4)
                        .put((byte) 0)
                        .put((byte) 0)
                        .putLong(1)
                        .putInt(0)
                        .putInt(4)
                        .array();
                final ByteBuf frame = Unpooled.directBuffer(payload.length).writeBytes(payload);
                final ChannelFuture frameWrite = channel.send(frame);
                final int zeroWrites =
                        channel.eventLoop().submit(channel::zeroWrites).sync().getNow();
                final List<Integer> progress =
                        channel.eventLoop().submit(channel::progress).sync().getNow();
                channel.eventLoop().submit(() -> channel.withdraw(frame)).sync();
                final ChannelFuture resetWrite =
                        channel.send(Unpooled.directBuffer(reset.length).writeBytes(reset));
                final byte[] actual = new byte[payload.length];
                new DataInputStream(peer.getInputStream()).readFully(actual);
                final byte[] actualReset = new byte[reset.length];
                new DataInputStream(peer.getInputStream()).readFully(actualReset);
                frameWrite.sync();
                resetWrite.sync();
                final int frameReferences = frame.refCnt();
                assertSoftly(softly -> {
                    softly.assertThat(zeroWrites).isPositive();
                    softly.assertThat(progress).isNotEmpty();
                    softly.assertThat(actual).containsExactly(payload);
                    softly.assertThat(actualReset).containsExactly(reset);
                    softly.assertThat(frameReferences).isZero();
                });
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    @Test
    void closingBackpressuredChannelReleasesPendingBuffers() throws IOException, InterruptedException {
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setReceiveBufferSize(4096);
            final ProgressChannel channel = (ProgressChannel) new Bootstrap()
                    .group(group)
                    .channel(ProgressChannel.class)
                    .option(ChannelOption.SO_SNDBUF, 4096)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                if (!peer.isConnected()) {
                    throw new AssertionError("The accepted peer socket must be connected before writes begin");
                }
                final ByteBuf pending = Unpooled.directBuffer(1024 * 1024).writeZero(1024 * 1024);
                final ChannelFuture pendingWrite = channel.send(pending);
                final int zeroWrites =
                        channel.eventLoop().submit(channel::zeroWrites).sync().getNow();
                channel.close().sync();
                final boolean writeSucceeded =
                        pendingWrite.awaitUninterruptibly().isSuccess();
                final boolean writeHasCause = pendingWrite.cause() != null;
                channel.eventLoop().submit(() -> {}).sync();
                final int pendingReferences = pending.refCnt();
                final int retainedBuffers = channel.eventLoop()
                        .submit(channel::retainedCount)
                        .sync()
                        .getNow();
                assertSoftly(softly -> {
                    softly.assertThat(zeroWrites).isPositive();
                    softly.assertThat(writeSucceeded).isFalse();
                    softly.assertThat(writeHasCause).isTrue();
                    softly.assertThat(pendingReferences).isZero();
                    softly.assertThat(retainedBuffers).isZero();
                });
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    @Test
    void rejectedEventLoopSubmissionReleasesFrame() throws IOException, InterruptedException {
        final NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final ProgressChannel channel = (ProgressChannel) new Bootstrap()
                    .group(group)
                    .channel(ProgressChannel.class)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                if (!peer.isConnected()) {
                    throw new AssertionError("The accepted peer socket must be connected before writes begin");
                }
                channel.close().sync();
                group.shutdownGracefully(0, 0, TimeUnit.SECONDS).sync();
                final ByteBuf frame = Unpooled.directBuffer(1).writeByte(1);
                final ChannelFuture result = channel.send(frame);
                final boolean writeSucceeded = result.awaitUninterruptibly().isSuccess();
                final int frameRefs = frame.refCnt();
                assertSoftly(softly -> {
                    softly.assertThat(writeSucceeded).isFalse();
                    softly.assertThat(frameRefs).isZero();
                });
            }
        } finally {
            group.shutdownGracefully(0, 0, TimeUnit.SECONDS).sync();
        }
    }
}
