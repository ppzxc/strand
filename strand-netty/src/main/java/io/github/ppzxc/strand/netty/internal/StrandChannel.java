package io.github.ppzxc.strand.netty.internal;

import io.netty.channel.Channel;
import io.netty.channel.socket.nio.NioSocketChannel;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import org.jspecify.annotations.NullMarked;

/// Adapts a Netty socket channel to the Strand transport.
@NullMarked
public class StrandChannel extends NioSocketChannel {
    public StrandChannel() {
        super();
    }

    public StrandChannel(final Channel parent, final SocketChannel socket) {
        super(parent, socket);
    }

    public int writeAttempt(final ByteBuffer bytes) throws IOException {
        return javaChannel().write(bytes);
    }

    public void shutdownOutputNow() throws IOException {
        javaChannel().shutdownOutput();
    }

    public boolean socketHeld() {
        return javaChannel().isRegistered();
    }
}
