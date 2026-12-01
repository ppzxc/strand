package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Result category for an attempted response. */
@NullMarked
@SuppressWarnings("PMD.LongVariable")
@PolicyException(
        rule = "PMD.LongVariable",
        reason = "The public RESOURCE_EXHAUSTED enum constant keeps the established API name.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public enum AcceptanceKind {
    ACCEPTED,
    ALREADY_RESPONDED,
    REQUEST_ENDED,
    RESOURCE_EXHAUSTED
}
