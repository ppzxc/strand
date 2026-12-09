package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class PreparationState {
    private final AtomicBoolean preparing = new AtomicBoolean(true);
    private final AtomicBoolean slotHeld = new AtomicBoolean(true);
    private final Runnable beforeFinish;
    private final Runnable beforeSlotRelease;

    public PreparationState() {
        this(() -> {}, () -> {});
    }

    PreparationState(final Runnable beforeFinish, final Runnable beforeSlotRelease) {
        this.beforeFinish = Objects.requireNonNull(beforeFinish);
        this.beforeSlotRelease = Objects.requireNonNull(beforeSlotRelease);
    }

    public boolean isPreparing() {
        return preparing.get();
    }

    public boolean finish() {
        return preparing.get() && finishAfterObservation();
    }

    private boolean finishAfterObservation() {
        beforeFinish.run();
        return preparing.compareAndSet(true, false);
    }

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
