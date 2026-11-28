package io.github.ppzxc.strand.core.internal;

final class Deadlines {

    static final long NANOS_PER_MILLI = 1_000_000L;

    private Deadlines() {}

    static long millisToNanos(final long ms) {
        return ms > Long.MAX_VALUE / NANOS_PER_MILLI ? Long.MAX_VALUE : ms * NANOS_PER_MILLI;
    }

    static long after(final long deadline) {
        return plus(deadline, 1);
    }

    static long plus(final long at, final long ms) {
        final long sum = at + ms;
        return sum < at ? Long.MAX_VALUE : sum;
    }
}
