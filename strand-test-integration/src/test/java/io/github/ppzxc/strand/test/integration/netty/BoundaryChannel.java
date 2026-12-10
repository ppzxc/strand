package io.github.ppzxc.strand.test.integration.netty;

import io.netty.channel.socket.nio.NioSocketChannel;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.jspecify.annotations.NullMarked;

@NullMarked
public class BoundaryChannel extends NioSocketChannel {
    public int readAttempt(final ByteBuffer bytes) throws IOException {
        if (!eventLoop().inEventLoop()) {
            throw new IllegalStateException("read must run on event loop");
        }
        return javaChannel().read(bytes);
    }

    public int writeAttempt(final ByteBuffer bytes) throws IOException {
        if (!eventLoop().inEventLoop()) {
            throw new IllegalStateException("write must run on event loop");
        }
        return javaChannel().write(bytes);
    }
}
