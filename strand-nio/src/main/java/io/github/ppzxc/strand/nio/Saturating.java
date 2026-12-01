package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class Saturating {
    private Saturating() {}

    static long add(final long left, final long right) {
        final long sum = left + right;
        final boolean overflowed = ((left ^ sum) & (right ^ sum)) < 0;
        return overflowed ? (left < 0 ? Long.MIN_VALUE : Long.MAX_VALUE) : sum;
    }
}
