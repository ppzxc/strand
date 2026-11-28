package io.github.ppzxc.strand.netty;

import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Describes the authenticated principal and its remote address.
@NullMarked
public final class AuthenticatedPeer {
    private final Object principal;
    private final SocketAddress remoteAddress;

    AuthenticatedPeer(final Object principal, final SocketAddress remoteAddress) {
        this.principal = Objects.requireNonNull(principal);
        this.remoteAddress = Objects.requireNonNull(remoteAddress);
    }

    /// Returns the authenticated principal.
    public Object principal() {
        return principal;
    }

    /// Returns the address of the authenticated peer.
    public SocketAddress remoteAddress() {
        return remoteAddress;
    }

    /// Returns a description that omits the principal.
    @Override
    public String toString() {
        return "AuthenticatedPeer[remoteAddress=" + remoteAddress + "]";
    }
}
