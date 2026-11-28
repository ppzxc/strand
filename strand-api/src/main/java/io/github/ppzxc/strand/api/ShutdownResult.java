package io.github.ppzxc.strand.api;

import java.io.Serializable;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public final class ShutdownResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private final ShutdownKind kind;

    @SuppressWarnings("serial")
    private final Map<Resource, Long> remaining;

    private ShutdownResult(final ShutdownKind kind, final Map<Resource, Long> remaining) {
        this.kind = kind;
        final EnumMap<Resource, Long> snapshot = new EnumMap<>(Resource.class);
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
        return kind;
    }

    public Map<Resource, Long> remainingResources() {
        return remaining;
    }
}
