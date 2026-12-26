package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.Objects;

public final class ConnectionLimits {
    private final long[] values;

    private ConnectionLimits(final long... values) {
        this.values = values;
    }

    public long get(final Resource resource) {
        final long value = values[resource.slot()];
        if (value == LimitBuilder.UNCONFIGURED) {
            throw new IllegalArgumentException("resource is not connection-scoped");
        }
        return value;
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

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder extends LimitBuilder<Builder> {
        @Override
        Builder self() {
            return this;
        }

        @CanIgnoreReturnValue
        public Builder progressBytes(final MinimumProgressSpace space) {
            Objects.requireNonNull(space, "space");
            return progressBytes(
                    space.get(Resource.FRAME_ASSEMBLY_BYTES),
                    space.get(Resource.CONTROL_OUTPUT_BYTES),
                    space.get(Resource.RESULT_EVENT_BYTES),
                    space.get(Resource.TLS_PLAINTEXT_BYTES),
                    space.get(Resource.TLS_CIPHERTEXT_BYTES),
                    space.get(Resource.TLS_CONTROL_BYTES));
        }

        public ConnectionLimits build() {
            return new ConnectionLimits(finish(14));
        }
    }
}
