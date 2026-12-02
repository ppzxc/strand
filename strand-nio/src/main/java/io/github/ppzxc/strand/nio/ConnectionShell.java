package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import java.net.SocketAddress;
import org.jspecify.annotations.NullMarked;

/** Close and usage operations shared by a live NIO connection. */
@SuppressWarnings({"PMD.PublicMemberInNonPublicType", "NullAway.Init"})
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason =
                "Connection close and usage methods stay public on the NIO connection through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "NullAway.Init",
        reason =
                "The connection subclass assigns this engine immediately after the base constructor returns, before any caller can use the connection.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ConnectionShell {
    ConnectionEngine engine;
    private final SocketAddress peerAddress;

    ConnectionShell(final SocketAddress peerAddress) {
        this.peerAddress = peerAddress;
    }

    public void close() {
        engine.close();
    }

    public void abort() {
        engine.abort();
    }

    public void expireCredential() {
        engine.expireCredential();
    }

    public void revokeCredential() {
        engine.revokeCredential();
    }

    public void closeExcessiveUse() {
        engine.closeExcessiveUse();
    }

    public Result<CloseNotice> closed() {
        return engine.closed();
    }

    /** Returns the remote socket address for this connection. */
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /** Returns current and peak usage for a connection-scoped resource. */
    public ResourceUsage resourceUsage(final Resource resource) {
        return engine.usage(resource);
    }

    void shutdownClose() {
        engine.shutdownClose();
    }

    void shutdownAbort() {
        engine.shutdownAbort();
    }
}
