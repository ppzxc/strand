package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.io.IOException;
import java.nio.channels.SocketChannel;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/// Adapts a Netty server socket to the Strand listener.
@NullMarked
public final class StrandServerChannel extends NioServerSocketChannel {
    @Override
    @SuppressWarnings("THROWS_METHOD_THROWS_RUNTIMEEXCEPTION")
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            reason =
                    "After closing an accepted socket, the channel rethrows the original runtime failure so Netty preserves its event-loop failure semantics; wrapping or swallowing it changes behavior.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
