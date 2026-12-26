package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

public final class NioStrandConnection extends ConnectionShell {
    private final AtomicReference<@Nullable AuthenticatedPeer> peer = new AtomicReference<>();
    private final AtomicReference<OptionalLong> authLifetime = new AtomicReference<>(OptionalLong.empty());
    private final AtomicReference<OptionalLong> roundTripNanos = new AtomicReference<>(OptionalLong.empty());

    NioStrandConnection(final ConnectionParams params) {
        super(params.peerAddress());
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

    public AuthenticatedPeer authenticatedPeer() {
        return Objects.requireNonNull(peer.get(), "인증되지 않은 연결은 앱에 보이지 않는다");
    }

    public OptionalLong credentialLifetime() {
        return Objects.requireNonNull(authLifetime.get());
    }

    public Optional<Duration> lastPingRoundTrip() {
        final OptionalLong nanos = Objects.requireNonNull(roundTripNanos.get());
        return nanos.isPresent() ? Optional.of(Duration.ofNanos(nanos.getAsLong())) : Optional.empty();
    }

    void measuredPingRoundTrip(final OptionalLong value) {
        this.roundTripNanos.set(value);
    }

    void announcedCredentialLifetime(final OptionalLong value) {
        this.authLifetime.set(value);
    }

    void authenticated(final AuthenticatedPeer value) {
        this.peer.set(value);
    }
}
