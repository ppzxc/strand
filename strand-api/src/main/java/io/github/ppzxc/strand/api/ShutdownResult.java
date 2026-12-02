package io.github.ppzxc.strand.api;

import java.io.Serializable;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/// Describes whether shutdown completed or reached its deadline.
@NullMarked
public final class ShutdownResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private final ShutdownKind shutdownKind;

    @SuppressWarnings("serial")
    @PolicyException(
            rule = "serial",
            reason =
                    "The field stores an unmodifiable EnumMap but keeps Map as its serialized field type for compatibility.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Resource, Long> remaining;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason =
                    "The snapshot uses enum-keyed storage; a concurrent map is unnecessary and does not improve its immutable copy.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private ShutdownResult(final ShutdownKind kind, final Map<Resource, Long> remaining) {
        this.shutdownKind = kind;
        final Map<Resource, Long> snapshot = new EnumMap<>(Resource.class);
        snapshot.putAll(remaining);
        this.remaining = Collections.unmodifiableMap(snapshot);
    }

    /// Creates a result for shutdown completed before its deadline.
    public static ShutdownResult completed() {
        return new ShutdownResult(ShutdownKind.COMPLETED, Collections.emptyMap());
    }

    /// Creates a result with the resources still reserved at the deadline.
    public static ShutdownResult deadlineExceeded(final Map<Resource, Long> remaining) {
        return new ShutdownResult(ShutdownKind.DEADLINE_EXCEEDED, remaining);
    }

    /// Returns whether shutdown completed or exceeded its deadline.
    public ShutdownKind kind() {
        return shutdownKind;
    }

    /// Returns a snapshot of resources that remained reserved at shutdown.
    public Map<Resource, Long> remainingResources() {
        return remaining;
    }
}
