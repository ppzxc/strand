package io.github.ppzxc.strand.netty;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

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
