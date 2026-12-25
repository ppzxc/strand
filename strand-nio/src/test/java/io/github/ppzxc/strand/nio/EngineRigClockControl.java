package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.time.Duration;

final class EngineRigClockControl {
    private final EngineRigClock clock;
    private final InMemoryPassage passage;

    EngineRigClockControl(final EngineRigClock clock, final InMemoryPassage passage) {
        this.clock = clock;
        this.passage = passage;
    }

    void advance(final Duration duration) {
        clock.advance(duration);
        passage.wakeup();
    }

    void failRead(final int index, final Error failure) {
        clock.failRead(index, failure);
    }
}
