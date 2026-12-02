package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

/// Holds credentials supplied by a Netty client.
@NullMarked
public final class Credentials {
    private static final Pattern MECHANISM_PATTERN = Pattern.compile("[A-Z0-9_-]{1,20}");

    private final String mechanismName;
    private final byte[] secretBytes;

    private Credentials(final String mechanism, final byte[] secret) {
        this.mechanismName = mechanism;
        this.secretBytes = secret;
    }

    /// Creates credentials with a copied secret.
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static Credentials of(final String mechanism, final byte[] secret) {
        Objects.requireNonNull(mechanism, "mechanism");
        Objects.requireNonNull(secret, "secret");
        if (!MECHANISM_PATTERN.matcher(mechanism).matches()) {
            throw new IllegalArgumentException("AUTH 메커니즘이 문법(대문자·숫자·하이픈·밑줄 1~20자)을 어긴다");
        }
        return new Credentials(mechanism, secret.clone());
    }

    /// Returns the credential mechanism.
    public String mechanism() {
        return mechanismName;
    }

    /// Returns a copy of the credential secret.
    public byte[] secret() {
        return secretBytes.clone();
    }

    /// Returns a description that omits the secret.
    @Override
    public String toString() {
        return "Credentials[mechanism=" + mechanismName + ", secret=<redacted>]";
    }
}
