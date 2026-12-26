package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public final class ResourceLimits {
    private final ConnectionLimits connection;
    private final OwnerLimits owner;

    private ResourceLimits(final ConnectionLimits connection, final OwnerLimits owner) {
        this.connection = connection;
        this.owner = owner;
    }

    public ConnectionLimits perConnection() {
        return connection;
    }

    public OwnerLimits perOwner() {
        return owner;
    }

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

    public static ResourceLimits forConnections(final ConnectionLimits perConnection, final long connections) {
        Objects.requireNonNull(perConnection, "perConnection");
        final OwnerLimits perOwner = OwnerLimits.builder()
                .preparingConnections(connections)
                .totalConnections(connections)
                .preparationTasks(connections, connections, connections)
                .outgoingRequests(
                        total(perConnection, Resource.OUTGOING_REQUESTS, connections),
                        total(perConnection, Resource.OUTGOING_BYTES, connections))
                .incomingRequests(
                        total(perConnection, Resource.INCOMING_REQUESTS, connections),
                        total(perConnection, Resource.INCOMING_BYTES, connections))
                .responseBytes(total(perConnection, Resource.RESPONSE_BYTES, connections))
                .handlerTasks(total(perConnection, Resource.HANDLER_TASKS, connections))
                .observations(total(perConnection, Resource.OBSERVATIONS, connections))
                .preparationBytes(total(perConnection, Resource.PREPARATION_BYTES, connections))
                .progressBytes(
                        total(perConnection, Resource.FRAME_ASSEMBLY_BYTES, connections),
                        total(perConnection, Resource.CONTROL_OUTPUT_BYTES, connections),
                        total(perConnection, Resource.RESULT_EVENT_BYTES, connections),
                        total(perConnection, Resource.TLS_PLAINTEXT_BYTES, connections),
                        total(perConnection, Resource.TLS_CIPHERTEXT_BYTES, connections),
                        total(perConnection, Resource.TLS_CONTROL_BYTES, connections))
                .build();
        return new ResourceLimits(perConnection, perOwner);
    }

    private static long total(final ConnectionLimits perConnection, final Resource resource, final long connections) {
        return Math.multiplyExact(perConnection.get(resource), connections);
    }

    public static Builder builder() {
        return new Builder();
    }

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
