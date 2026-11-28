package io.github.ppzxc.strand.api;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public final class ConnectionLimits {
    private final Map<Resource, Long> values;

    private ConnectionLimits(final Map<Resource, Long> values) {
        this.values = Collections.unmodifiableMap(values);
    }

    public long get(final Resource resource) {
        return Objects.requireNonNull(values.get(resource), "resource is not connection-scoped");
    }

    public void requireProgress(
            final long frame,
            final long control,
            final long result,
            final long plaintext,
            final long ciphertext,
            final long tlsControl) {
        final Resource[] kinds = {
            Resource.FRAME_ASSEMBLY_BYTES,
            Resource.CONTROL_OUTPUT_BYTES,
            Resource.RESULT_EVENT_BYTES,
            Resource.TLS_PLAINTEXT_BYTES,
            Resource.TLS_CIPHERTEXT_BYTES,
            Resource.TLS_CONTROL_BYTES
        };
        final long[] minimum = {frame, control, result, plaintext, ciphertext, tlsControl};
        for (int i = 0; i < kinds.length; i++) {
            final boolean mayBeZero = kinds[i].isTlsProgress();
            if (minimum[i] < 0 || (!mayBeZero && minimum[i] == 0) || get(kinds[i]) < minimum[i]) {
                throw new IllegalArgumentException("insufficient progress space: " + kinds[i] + " scope=per-connection"
                        + " required=" + minimum[i] + " configured=" + get(kinds[i]));
            }
        }
    }

    /// Creates a builder for per-connection resource limits.
    public static Builder builder() {
        return new Builder();
    }

    /// Builds immutable resource limits for one connection.
    public static final class Builder extends LimitBuilder<Builder> {
        @Override
        Builder self() {
            return this;
        }

        public ConnectionLimits build() {
            return new ConnectionLimits(finish(14));
        }
    }
}
