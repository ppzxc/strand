package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Describes the protocol core's certainty about request processing. */
@NullMarked
public enum Certainty {
    RESPONSE,

    NOT_PROCESSED,

    UNKNOWN
}
