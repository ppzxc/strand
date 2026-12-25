package io.github.ppzxc.strand.core.internal;

import java.util.OptionalLong;

final class CredentialExpiry {

    static final CredentialExpiry NONE = new CredentialExpiry(Long.MAX_VALUE);

    private static final long MILLIS_PER_SECOND = 1000L;

    private final long endsAt;

    private CredentialExpiry(final long endsAt) {
        this.endsAt = endsAt;
    }

    static CredentialExpiry after(final long now, final OptionalLong lifetimeSeconds) {
        return lifetimeSeconds.isPresent()
                ? new CredentialExpiry(Deadlines.plus(now, lifetimeSeconds.getAsLong() * MILLIS_PER_SECOND))
                : NONE;
    }

    boolean passed(final long now) {
        return now > endsAt;
    }

    OptionalLong nextAt() {
        return endsAt == NONE.endsAt ? OptionalLong.empty() : OptionalLong.of(Deadlines.after(endsAt));
    }
}
