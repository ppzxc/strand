package io.github.ppzxc.strand.netty.internal;

import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.List;

public final class StrandServerChannel extends NioServerSocketChannel {
    @Override
    protected int doReadMessages(final List<Object> buf) throws Exception {
        final SocketChannel accepted = javaChannel().accept();
        if (accepted == null) {
            return 0;
        }
        try {
            buf.add(new StrandChannel(this, accepted));
            return 1;
        } catch (RuntimeException e) {
            accepted.close();
            throw e;
        }
    }

    public boolean socketHeld() {
        return javaChannel().isRegistered();
    }
}
