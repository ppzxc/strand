package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AnonymousAuthentication implements EndpointDriver.Authentication {
    private final OptionalLong lifetime;

    AnonymousAuthentication(final OptionalLong lifetime) {
        this.lifetime = lifetime;
    }

    @Override
    public AuthDecision decide(final String mechanism, final byte[] credentials) {
        return Objects.equals(mechanism, "ANONYMOUS") && credentials.length == 0
                ? AuthDecision.PASS
                : AuthDecision.REJECT;
    }

    @Override
    public OptionalLong credentialLifetimeSeconds() {
        return lifetime;
    }
}
