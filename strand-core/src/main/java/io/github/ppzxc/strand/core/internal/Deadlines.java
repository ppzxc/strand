package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class Deadlines {

    static final long NANOS_PER_MILLI = 1_000_000L;

    private Deadlines() {}

    static long millisToNanos(final long milliseconds) {
        return milliseconds > Long.MAX_VALUE / NANOS_PER_MILLI ? Long.MAX_VALUE : milliseconds * NANOS_PER_MILLI;
    }

    static long after(final long deadline) {
        return plus(deadline, 1);
    }

    static long plus(final long base, final long increment) {
        final long sum = base + increment;
        return sum < base ? Long.MAX_VALUE : sum;
    }
}
