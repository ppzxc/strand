package io.github.ppzxc.strand.netty;

import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class Credentials {
    private static final Pattern MECHANISM_PATTERN = Pattern.compile("[A-Z0-9_-]{1,20}");

    private final String mechanismName;
    private final byte[] secretBytes;

    private Credentials(final String mechanism, final byte[] secret) {
        this.mechanismName = mechanism;
        this.secretBytes = secret;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    public static Credentials of(final String mechanism, final byte[] secret) {
        Objects.requireNonNull(mechanism, "mechanism");
        Objects.requireNonNull(secret, "secret");
        if (!MECHANISM_PATTERN.matcher(mechanism).matches()) {
            throw new IllegalArgumentException("AUTH 메커니즘이 문법(대문자·숫자·하이픈·밑줄 1~20자)을 어긴다");
        }
        return new Credentials(mechanism, secret.clone());
    }

    public String mechanism() {
        return mechanismName;
    }

    public byte[] secret() {
        return secretBytes.clone();
    }

    @Override
    public String toString() {
        return "Credentials[mechanism=" + mechanismName + ", secret=<redacted>]";
    }
}
