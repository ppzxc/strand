package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This deterministic test clock wakes the NIO in-memory passage after advancing time.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigClockControl {
    private final AtomicLong clock;
    private final InMemoryPassage passage;

    EngineRigClockControl(final AtomicLong clock, final InMemoryPassage passage) {
        this.clock = clock;
        this.passage = passage;
    }

    void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
        passage.wakeup();
    }
}
