package io.github.ppzxc.strand.nio;

import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Describes the authenticated peer and its remote address. */
@NullMarked
public final class AuthenticatedPeer {
    private final Object principalValue;
    private final SocketAddress peerAddress;

    AuthenticatedPeer(final Object principal, final SocketAddress remoteAddress) {
        this.principalValue = Objects.requireNonNull(principal);
        this.peerAddress = Objects.requireNonNull(remoteAddress);
    }

    /** Returns the principal accepted by the credential verifier. */
    public Object principal() {
        return principalValue;
    }

    /** Returns the authenticated peer's remote address. */
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /** Returns a representation that omits the principal. */
    @Override
    public String toString() {
        return "AuthenticatedPeer[remoteAddress=" + peerAddress + "]";
    }
}
