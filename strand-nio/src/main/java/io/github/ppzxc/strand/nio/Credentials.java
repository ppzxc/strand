package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

/** Holds the mechanism and secret bytes used for authentication. */
@NullMarked
public final class Credentials {
    private static final Pattern MECHANISM_PATTERN = Pattern.compile("[A-Z0-9_-]{1,20}");

    private final String mechanismValue;
    private final byte[] secretValue;

    private Credentials(final String mechanism, final byte[] secret) {
        this.mechanismValue = mechanism;
        this.secretValue = secret;
    }

    /** Creates credentials after validating the mechanism and copying the secret. */
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name and keeps credential construction concise.",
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

    /** Returns the authentication mechanism name. */
    public String mechanism() {
        return mechanismValue;
    }

    /** Returns a copy of the secret bytes. */
    public byte[] secret() {
        return secretValue.clone();
    }

    /** Returns a representation that redacts the secret. */
    @Override
    public String toString() {
        return "Credentials[mechanism=" + mechanismValue + ", secret=<redacted>]";
    }
}
