package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.Result;
import java.net.SocketAddress;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Represents a live NIO-backed Strand connection. */
@NullMarked
public final class NioStrandConnection {
    private final ConnectionEngine engine;
    private final SocketAddress peerAddress;
    private final AtomicReference<@Nullable AuthenticatedPeer> peer = new AtomicReference<>();
    private final AtomicReference<OptionalLong> authLifetime = new AtomicReference<>(OptionalLong.empty());

    NioStrandConnection(final ConnectionParams params) {
        this.peerAddress = params.peerAddress();
        this.engine = new ConnectionEngine(this, params);
    }

    void start() {
        engine.start();
    }

    public RequestHandle request(final Request request) {
        return engine.request(Objects.requireNonNull(request, "request"), RequestOptions.noDeadline());
    }

    public RequestHandle request(final Request request, final RequestOptions options) {
        return engine.request(Objects.requireNonNull(request, "request"), Objects.requireNonNull(options, "options"));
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

    /** Returns the authenticated peer for this connection. */
    public AuthenticatedPeer authenticatedPeer() {

        return Objects.requireNonNull(peer.get(), "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    /** Returns the remaining credential lifetime when the server supplied one. */
    public OptionalLong credentialLifetime() {
        return Objects.requireNonNull(authLifetime.get());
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

    void announcedCredentialLifetime(final OptionalLong value) {
        this.authLifetime.set(value);
    }

    void authenticated(final AuthenticatedPeer value) {
        this.peer.set(value);
    }
}
