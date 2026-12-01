package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Combines per-connection and per-owner resource limits. */
@NullMarked
public final class ResourceLimits {
    private final ConnectionLimits connection;
    private final OwnerLimits owner;

    private ResourceLimits(final ConnectionLimits connection, final OwnerLimits owner) {
        this.connection = connection;
        this.owner = owner;
    }

    /// Returns limits shared by each connection independently.
    public ConnectionLimits perConnection() {
        return connection;
    }

    /// Returns limits shared by all connections owned by one strand.
    public OwnerLimits perOwner() {
        return owner;
    }

    /// Validates that the configured scopes can make progress on every resource.
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "PMD requires uninitialized locals at block start, conflicting with Error Prone InitializeInline.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void requireProgress(
            final long frame,
            final long control,
            final long result,
            final long plaintext,
            final long ciphertext,
            final long tlsControl) {
        connection.requireProgress(frame, control, result, plaintext, ciphertext, tlsControl);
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
            if (owner.get(kinds[i]) < minimum[i]) {
                throw new IllegalArgumentException("insufficient progress space: " + kinds[i]
                        + " scope=per-owner required=" + minimum[i] + " configured=" + owner.get(kinds[i]));
            }
        }
    }

    /// Creates a builder that requires limits for both ownership scopes.
    public static Builder builder() {
        return new Builder();
    }

    /// Builds the combined limits for connection and owner scopes.
    public static final class Builder {
        private @Nullable ConnectionLimits connection;
        private @Nullable OwnerLimits owner;

        @CanIgnoreReturnValue
        public Builder perConnection(final ConnectionLimits value) {
            connection = Objects.requireNonNull(value);
            return this;
        }

        @CanIgnoreReturnValue
        public Builder perOwner(final OwnerLimits value) {
            owner = Objects.requireNonNull(value);
            return this;
        }

        public ResourceLimits build() {
            if (connection == null || owner == null) {
                throw new IllegalStateException("both scopes are required");
            }
            return new ResourceLimits(connection, owner);
        }
    }
}
