package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings({"PMD.ShortVariable", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@PolicyException(
        rule = "PMD.ShortVariable",
        reason = "The short field creates a real expiry fixture.",
        approvedBy = "test",
        reviewBy = "2026-11-25")
@PolicyException(
        rule = "PMD.FieldDeclarationsShouldBeAtStartOfClass",
        reason = "The field order creates a second real expiry fixture.",
        approvedBy = "test",
        reviewBy = "2026-11-25")
final class ExpiredPolicyFixture {
    int value() {
        return p;
    }

    private int p;
}
