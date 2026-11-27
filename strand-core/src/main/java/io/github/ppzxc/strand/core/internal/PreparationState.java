package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

/// Stores the preparation outcome and slot ownership for a connection.
///
/// Readiness and failure race to claim the same terminal transition.
@NullMarked
public final class PreparationState {
    private final AtomicBoolean preparing = new AtomicBoolean(true);
    private final AtomicBoolean slotHeld = new AtomicBoolean(true);
    private final Runnable beforeFinish;
    private final Runnable beforeSlotRelease;

    /// Creates a fresh preparation state.
    public PreparationState() {
        this(() -> {}, () -> {});
    }

    /// Creates preparation state with hooks for deterministic transition tests.
    PreparationState(final Runnable beforeFinish, final Runnable beforeSlotRelease) {
        this.beforeFinish = Objects.requireNonNull(beforeFinish);
        this.beforeSlotRelease = Objects.requireNonNull(beforeSlotRelease);
    }

    /// Reports whether preparation is still pending.
    public boolean isPreparing() {
        return preparing.get();
    }

    /// Claims the terminal transition once.
    public boolean finish() {
        return preparing.get() && finishAfterObservation();
    }

    private boolean finishAfterObservation() {
        beforeFinish.run();
        return preparing.compareAndSet(true, false);
    }

    /// Releases the preparation slot at most once.
    ///
    /// @param release action that returns the slot to its owner
    /// @return whether this call performed the release
    public boolean releaseSlot(final Runnable release) {
        Objects.requireNonNull(release);
        return slotHeld.get() && releaseSlotAfterObservation(release);
    }

    private boolean releaseSlotAfterObservation(final Runnable release) {
        beforeSlotRelease.run();
        return slotHeld.compareAndSet(true, false) && runRelease(release);
    }

    private static boolean runRelease(final Runnable release) {
        release.run();
        return true;
    }
}
