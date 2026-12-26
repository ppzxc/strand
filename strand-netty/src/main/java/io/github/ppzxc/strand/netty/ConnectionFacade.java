package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.PublicMemberInNonPublicType"})
class ConnectionFacade {
    final ConnectionEngine engine;

    final AtomicReference<@Nullable AuthenticatedPeer> peer = new AtomicReference<>();

    final AtomicReference<OptionalLong> credentialTtl = new AtomicReference<>(OptionalLong.empty());

    private final AtomicReference<OptionalLong> roundTripNanos = new AtomicReference<>(OptionalLong.empty());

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

    void measuredPingRoundTrip(final OptionalLong value) {
        roundTripNanos.set(value);
    }

    void authenticated(final AuthenticatedPeer value) {
        peer.set(value);
    }

    public AuthenticatedPeer authenticatedPeer() {
        return Objects.requireNonNull(peer.get(), "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    public OptionalLong credentialLifetime() {
        return Objects.requireNonNull(credentialTtl.get());
    }

    public Optional<Duration> lastPingRoundTrip() {
        final OptionalLong nanos = Objects.requireNonNull(roundTripNanos.get());
        return nanos.isPresent() ? Optional.of(Duration.ofNanos(nanos.getAsLong())) : Optional.empty();
    }
}
