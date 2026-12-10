package io.github.ppzxc.strand.test.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWriteBoundaryTest {
    @Test
    @SuppressWarnings("PMD.CloseResource")
    void actualSocketWriteReportsBytesBeforeFrameIsComplete() throws IOException, InterruptedException {
        final EventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(BoundaryChannel.class)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                final byte[] payload = {1, 2, 3, 4};
                final EventLoop eventLoop = channel.eventLoop();
                final Future<Integer> write = eventLoop.submit(() -> channel.writeAttempt(ByteBuffer.wrap(payload)));
                write.sync();
                final int written = write.getNow();
                SocketAssertions.requireCompleteWrite(written, payload.length);
                final byte[] received = new byte[4];
                new DataInputStream(peer.getInputStream()).readFully(received);
                assertThat(received).containsExactly(payload);
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    @Test
    @SuppressWarnings("PMD.CloseResource")
    void nonReadingPeerEventuallyProducesActualZeroAndPartialWrites() throws IOException, InterruptedException {
        final EventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setReceiveBufferSize(4096);
            final BoundaryChannel channel = (BoundaryChannel) new Bootstrap()
                    .group(group)
                    .channel(BoundaryChannel.class)
                    .option(ChannelOption.SO_SNDBUF, 4096)
                    .handler(new EmptyChannelInitializer())
                    .connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()))
                    .sync()
                    .channel();
            try (Socket peer = listener.accept()) {
                SocketAssertions.requireConnected(peer);
                final EventLoop eventLoop = channel.eventLoop();
                final Future<int[]> writeProgress = eventLoop.submit(() -> writeUntilBackpressure(channel));
                writeProgress.sync();
                final int[] progress = writeProgress.getNow();
                assertThat(progress[0] > 0 && progress[1] == 1)
                        .as("observed both partial and zero socket writes")
                        .isTrue();
            } finally {
                channel.close().sync();
            }
        } finally {
            group.shutdownGracefully().sync();
        }
    }

    private static int[] writeUntilBackpressure(final BoundaryChannel channel) throws IOException {
        final ByteBuffer frame = ByteBuffer.allocate(1024 * 1024);
        int partial = 0;
        int zero = 0;
        for (int i = 0; i < 256; i++) {
            frame.clear();
            final int written = channel.writeAttempt(frame);
            if (written == 0) {
                zero++;
                break;
            }
            if (written < frame.capacity()) {
                partial++;
            }
        }
        return new int[] {partial, zero};
    }
}
