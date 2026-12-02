package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Represents a live NIO-backed Strand connection. */
@NullMarked
public final class NioStrandConnection extends ConnectionShell {
    private final AtomicReference<@Nullable AuthenticatedPeer> peer = new AtomicReference<>();
    private final AtomicReference<OptionalLong> authLifetime = new AtomicReference<>(OptionalLong.empty());

    NioStrandConnection(final ConnectionParams params) {
        super(params.peerAddress());
        this.engine = new ConnectionEngine(this, params);
    }

    void start() {
        engine.start();
    }

    /** Sends a request with default request options. */
    public RequestHandle request(final Request request) {
        return engine.request(Objects.requireNonNull(request, "request"), RequestOptions.noDeadline());
    }

    /** Sends a request with the supplied options. */
    public RequestHandle request(final Request request, final RequestOptions options) {
        return engine.request(Objects.requireNonNull(request, "request"), Objects.requireNonNull(options, "options"));
    }

    /** Returns the authenticated peer for this connection. */
    public AuthenticatedPeer authenticatedPeer() {
        return Objects.requireNonNull(peer.get(), "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    /** Returns the remaining credential lifetime when the server supplied one. */
    public OptionalLong credentialLifetime() {
        return Objects.requireNonNull(authLifetime.get());
    }

    void announcedCredentialLifetime(final OptionalLong value) {
        this.authLifetime.set(value);
    }

    void authenticated(final AuthenticatedPeer value) {
        this.peer.set(value);
    }
}
