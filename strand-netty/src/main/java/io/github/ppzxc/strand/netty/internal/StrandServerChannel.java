package io.github.ppzxc.strand.netty.internal;

import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.io.IOException;
import java.nio.channels.SocketChannel;
import java.nio.channels.spi.SelectorProvider;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/// Adapts a Netty server socket to the Strand listener.
@NullMarked
public final class StrandServerChannel extends NioServerSocketChannel {
    public StrandServerChannel() {
        super(SelectorProvider.provider());
    }

    @Override
    @SuppressWarnings({
        "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
        "PMD.CloseResource",
        "PMD.OnlyOneReturn",
        "PMD.AvoidCatchingGenericException"
    })
    protected int doReadMessages(final List<Object> buf) throws IOException {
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
