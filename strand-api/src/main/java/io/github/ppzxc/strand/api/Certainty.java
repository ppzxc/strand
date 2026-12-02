package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/// Describes how certain the sender can be about request processing.
@NullMarked
public enum Certainty {
    RESPONSE,
    NOT_PROCESSED,
    UNKNOWN
}
