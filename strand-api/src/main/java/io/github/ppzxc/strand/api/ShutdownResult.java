package io.github.ppzxc.strand.api;

import java.io.Serializable;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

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

    public static ShutdownResult completed() {
        return new ShutdownResult(ShutdownKind.COMPLETED, Collections.emptyMap());
    }

    public static ShutdownResult deadlineExceeded(final Map<Resource, Long> remaining) {
        return new ShutdownResult(ShutdownKind.DEADLINE_EXCEEDED, remaining);
    }

    public ShutdownKind kind() {
        return shutdownKind;
    }

    public Map<Resource, Long> remainingResources() {
        return remaining;
    }
}
