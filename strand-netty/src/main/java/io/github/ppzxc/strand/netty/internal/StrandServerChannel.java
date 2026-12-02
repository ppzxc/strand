package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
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
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "Netty's read contract returns the accepted-channel count; the early exits preserve channel ownership and close-on-failure behavior.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason = "The accepted socket transfers to StrandChannel; the catch closes it if ownership transfer fails.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            reason =
                    "After closing an accepted socket, the channel rethrows the original runtime failure so Netty preserves its event-loop failure semantics; wrapping or swallowing it changes behavior.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Any runtime failure while transferring the accepted socket must close it before the same failure reaches Netty.",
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
