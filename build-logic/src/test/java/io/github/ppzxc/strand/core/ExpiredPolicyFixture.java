package io.github.ppzxc.strand.core;

import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.ShortVariable")
@PolicyException(
        rule = "PMD.ShortVariable",
        reason = "The short field creates the expiry fixture.",
        approvedBy = "test",
        reviewBy = "2026-11-25")
final class ExpiredPolicyFixture {
    private int p;

    int value() {
        return p;
    }
}
