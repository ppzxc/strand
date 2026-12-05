package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Result category for an attempted response. */
@NullMarked
@SuppressWarnings("PMD.LongVariable")
public enum AcceptanceKind {
    ACCEPTED,
    ALREADY_RESPONDED,
    REQUEST_ENDED,
    RESOURCE_EXHAUSTED
}
