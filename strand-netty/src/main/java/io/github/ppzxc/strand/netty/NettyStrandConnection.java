package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Objects;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Represents one connection managed by the Netty transport.
@NullMarked
public final class NettyStrandConnection {
    private final ConnectionEngine engine;
    private final SocketAddress remoteAddress;
    private volatile @Nullable AuthenticatedPeer peer;
    private volatile OptionalLong credentialLifetime = OptionalLong.empty();

    NettyStrandConnection(final ConnectionParams params, final StrandChannel channel) {
        this.remoteAddress = params.remoteAddress;
        this.engine = new ConnectionEngine(this, params, channel);
    }

    void startClient(final InetSocketAddress target) {
        engine.startClient(target);
    }

    void startServer() {
        engine.startServer();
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

    /// Returns the authenticated peer details.
    public AuthenticatedPeer authenticatedPeer() {
        return Objects.requireNonNull(peer, "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    /// Returns the remaining credential lifetime when known.
    public OptionalLong credentialLifetime() {
        return credentialLifetime;
    }

    /// Returns the remote address of this connection.
    public SocketAddress remoteAddress() {
        return remoteAddress;
    }

    /// Returns usage for an owner-scoped resource.
    public ResourceUsage resourceUsage(final Resource resource) {
        return engine.usage(resource);
    }

    void shutdownClose() {
        engine.shutdownClose();
    }

    void shutdownAbort() {
        engine.shutdownAbort();
    }

    void announcedCredentialLifetime(final OptionalLong value) {
        this.credentialLifetime = value;
    }

    void authenticated(final AuthenticatedPeer value) {
        this.peer = value;
    }
}
