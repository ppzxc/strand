package io.github.ppzxc.strand.netty;

final class Saturating {
    private Saturating() {}

    static long add(final long leftValue, final long rightValue) {
        final long sum = leftValue + rightValue;
        final boolean overflow = ((leftValue ^ sum) & (rightValue ^ sum)) < 0;
        return overflow ? (leftValue < 0 ? Long.MIN_VALUE : Long.MAX_VALUE) : sum;
    }
}
