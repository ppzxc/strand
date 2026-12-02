package io.github.ppzxc.strand.netty;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/// Holds a prepared handler until its owner claims it or releases it.
@NullMarked
public final class UnreleasedHandler {
    private final PreparedHandler prepared;
    private final UnreleasedHandlers registry;
    private final Runnable releaseSlot;
    private final AtomicBoolean claimed = new AtomicBoolean();

    UnreleasedHandler(final PreparedHandler prepared, final UnreleasedHandlers registry, final Runnable releaseSlot) {
        this.prepared = prepared;
        this.registry = registry;
        this.releaseSlot = releaseSlot;
    }

    /// Claims the prepared handler once and releases its reservation.
    public Optional<PreparedHandler> claim() {
        final boolean firstClaim = claimed.compareAndSet(false, true);
        Optional<PreparedHandler> result = Optional.empty();
        if (firstClaim) {
            registry.remove(this);
            releaseSlot.run();
            result = Optional.of(prepared);
        }
        return result;
    }
}
