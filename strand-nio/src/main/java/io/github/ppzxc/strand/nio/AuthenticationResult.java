package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.util.Objects;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Carries the outcome of credential verification. */
@NullMarked
public final class AuthenticationResult {
    enum Kind {
        ACCEPTED,
        REJECTED,
        UNAVAILABLE
    }

    private final Kind resultKind;
    private final @Nullable Object principalValue;
    private final OptionalLong lifetimeValue;

    private AuthenticationResult(final Kind kind, final @Nullable Object principal, final OptionalLong lifetime) {
        this.resultKind = kind;
        this.principalValue = principal;
        this.lifetimeValue = lifetime;
    }

    /** Creates an accepted result without a credential lifetime. */
    public static AuthenticationResult accepted(final Object principal) {
        return new AuthenticationResult(
                Kind.ACCEPTED, Objects.requireNonNull(principal, "principal"), OptionalLong.empty());
    }

    /** Creates an accepted result with an unsigned 32-bit lifetime in seconds. */
    public static AuthenticationResult accepted(final Object principal, final long lifetimeSeconds) {
        if (!EndpointConfig.isUnsigned32(lifetimeSeconds)) {
            throw new IllegalArgumentException("수명은 부호 없는 32비트 정수여야 한다: " + lifetimeSeconds);
        }
        return new AuthenticationResult(
                Kind.ACCEPTED, Objects.requireNonNull(principal, "principal"), OptionalLong.of(lifetimeSeconds));
    }

    /** Creates a result that rejects the credentials. */
    public static AuthenticationResult rejected() {
        return new AuthenticationResult(Kind.REJECTED, null, OptionalLong.empty());
    }

    /** Creates a result that reports the verifier as unavailable. */
    public static AuthenticationResult unavailable() {
        return new AuthenticationResult(Kind.UNAVAILABLE, null, OptionalLong.empty());
    }

    Kind kind() {
        return resultKind;
    }

    @Nullable
    Object principal() {
        return principalValue;
    }

    OptionalLong lifetime() {
        return lifetimeValue;
    }
}
