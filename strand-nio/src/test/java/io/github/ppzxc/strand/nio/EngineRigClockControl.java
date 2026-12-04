package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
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
