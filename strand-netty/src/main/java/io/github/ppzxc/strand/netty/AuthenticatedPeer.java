package io.github.ppzxc.strand.netty;

import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class AuthenticatedPeer {
    private final Object principalValue;
    private final SocketAddress peerAddress;

    AuthenticatedPeer(final Object principal, final SocketAddress remoteAddress) {
        this.principalValue = Objects.requireNonNull(principal);
        this.peerAddress = Objects.requireNonNull(remoteAddress);
    }

    public Object principal() {
        return principalValue;
    }

    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    @Override
    public String toString() {
        return "AuthenticatedPeer[remoteAddress=" + peerAddress + "]";
    }
}
