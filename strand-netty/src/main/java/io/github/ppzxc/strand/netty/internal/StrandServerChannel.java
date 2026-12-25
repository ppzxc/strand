package io.github.ppzxc.strand.netty.internal;

import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.io.IOException;
import java.nio.channels.SocketChannel;
import java.nio.channels.spi.SelectorProvider;
import java.util.List;

public final class StrandServerChannel extends NioServerSocketChannel {
    public StrandServerChannel() {
        super(SelectorProvider.provider());
    }

    @Override
    protected int doReadMessages(final List<Object> buf) throws IOException {
        final SocketChannel accepted = javaChannel().accept();
        if (accepted != null) {
            buf.add(accepted);
        }
        return accepted == null ? 0 : 1;
    }

    public boolean socketHeld() {
        return javaChannel().isRegistered();
    }
}
