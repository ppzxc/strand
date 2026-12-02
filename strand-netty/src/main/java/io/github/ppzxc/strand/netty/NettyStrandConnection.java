package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Represents one connection managed by the Netty transport.
@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "The connection facade delegates the socket to the netty.internal channel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class NettyStrandConnection extends ConnectionFacade {
    private final SocketAddress peerAddress;

    NettyStrandConnection(final ConnectionParams params, final StrandChannel channel) {
        super(params, channel);
        this.peerAddress = params.peerAddress();
    }

    /// Sends a request with default request options.
    public RequestHandle request(final Request request) {
        return engine.request(Objects.requireNonNull(request, "request"), RequestOptions.noDeadline());
    }

    /// Sends a request with the supplied options.
    public RequestHandle request(final Request request, final RequestOptions options) {
        return engine.request(Objects.requireNonNull(request, "request"), Objects.requireNonNull(options, "options"));
    }

    /// Closes this connection after pending work finishes.
    public void close() {
        engine.close();
    }

    /// Aborts this connection.
    public void abort() {
        engine.abort();
    }

    /// Expires the credential associated with this connection.
    public void expireCredential() {
        engine.expireCredential();
    }

    /// Revokes the credential associated with this connection.
    public void revokeCredential() {
        engine.revokeCredential();
    }

    /// Closes this connection after excessive use.
    public void closeExcessiveUse() {
        engine.closeExcessiveUse();
    }

    /// Returns the result that completes when the connection closes.
    public Result<CloseNotice> closed() {
        return engine.closed();
    }

    /// Returns the remote address of this connection.
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /// Returns usage for an owner-scoped resource.
    public ResourceUsage resourceUsage(final Resource resource) {
        return engine.usage(resource);
    }
}
