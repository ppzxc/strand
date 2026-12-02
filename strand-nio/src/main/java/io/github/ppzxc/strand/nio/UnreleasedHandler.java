package io.github.ppzxc.strand.nio;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/// Holds a prepared handler until its owner claims it or releases it.
@NullMarked
public final class UnreleasedHandler {
    private final PreparedHandler prepared;
    private final UnreleasedHandlers registry;
    private final Runnable releaseWork;
    private final AtomicBoolean claimed = new AtomicBoolean();

    UnreleasedHandler(final PreparedHandler prepared, final UnreleasedHandlers registry, final Runnable releaseWork) {
        this.prepared = prepared;
        this.registry = registry;
        this.releaseWork = releaseWork;
    }

    /// Claims the prepared handler once and releases its reservation.
    public Optional<PreparedHandler> claim() {
        final boolean firstClaim = claimed.compareAndSet(false, true);
        if (firstClaim) {
            registry.remove(this);
            releaseWork.run();
        }
        return firstClaim ? Optional.of(prepared) : Optional.empty();
    }
}
