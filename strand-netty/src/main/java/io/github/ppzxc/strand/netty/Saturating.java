package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class Saturating {
    private Saturating() {}

    static long add(final long a, final long b) {
        final long sum = a + b;
        if (((a ^ sum) & (b ^ sum)) < 0) {
            return a < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return sum;
    }
}
