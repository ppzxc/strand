package io.github.ppzxc.strand.netty;

import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Describes the authenticated principal and its remote address.
@NullMarked
public final class AuthenticatedPeer {
    private final Object principalValue;
    private final SocketAddress peerAddress;

    AuthenticatedPeer(final Object principal, final SocketAddress remoteAddress) {
        this.principalValue = Objects.requireNonNull(principal);
        this.peerAddress = Objects.requireNonNull(remoteAddress);
    }

    /// Returns the authenticated principal.
    public Object principal() {
        return principalValue;
    }

    /// Returns the address of the authenticated peer.
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /// Returns a description that omits the principal.
    @Override
    public String toString() {
        return "AuthenticatedPeer[remoteAddress=" + peerAddress + "]";
    }
}
