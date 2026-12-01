package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TcpLoopbackPeer {
    private final SocketChannel socketChannel;

    TcpLoopbackPeer(final SocketChannel channel) {
        this.socketChannel = channel;
    }

    SocketChannel channel() {
        return socketChannel;
    }

    void write(final ByteBuffer source) throws IOException {
        socketChannel.write(source);
    }

    int read(final ByteBuffer target) throws IOException {
        return socketChannel.read(target);
    }

    void configureBlocking(final boolean blocking) throws IOException {
        socketChannel.configureBlocking(blocking);
    }

    void shutdownOutput() throws IOException {
        socketChannel.shutdownOutput();
    }

    void reset() throws IOException {
        socketChannel.setOption(StandardSocketOptions.SO_LINGER, 0);
        socketChannel.close();
    }

    void close() throws IOException {
        socketChannel.close();
    }
}
