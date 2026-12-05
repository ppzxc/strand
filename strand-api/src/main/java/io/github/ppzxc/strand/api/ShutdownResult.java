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
    private final Map<Resource, Long> remaining;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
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
