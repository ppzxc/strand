package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.PublicMemberInNonPublicType"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Connection startup installs the netty.internal channel on the connection engine.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public peer accessors are declared here so NettyStrandConnection stays within the method limit.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ConnectionFacade {
    final ConnectionEngine engine;

    final AtomicReference<@Nullable AuthenticatedPeer> peer = new AtomicReference<>();

    final AtomicReference<OptionalLong> credentialTtl = new AtomicReference<>(OptionalLong.empty());

    ConnectionFacade(final ConnectionParams params, final StrandChannel channel) {
        this.engine = new ConnectionEngine((NettyStrandConnection) this, params, channel);
    }

    void startClient(final InetSocketAddress target) {
        engine.startClient(target);
    }

    void startServer() {
        engine.startServer();
    }

    void shutdownClose() {
        engine.shutdownClose();
    }

    void shutdownAbort() {
        engine.shutdownAbort();
    }

    void announcedCredentialLifetime(final OptionalLong value) {
        credentialTtl.set(value);
    }

    void authenticated(final AuthenticatedPeer value) {
        peer.set(value);
    }

    /// Returns the authenticated peer details.
    public AuthenticatedPeer authenticatedPeer() {
        return Objects.requireNonNull(peer.get(), "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    /// Returns the remaining credential lifetime when known.
    public OptionalLong credentialLifetime() {
        return Objects.requireNonNull(credentialTtl.get());
    }
}
