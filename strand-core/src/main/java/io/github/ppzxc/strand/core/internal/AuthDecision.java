package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Authentication result used by the protocol state machine. */
@NullMarked
public enum AuthDecision {
    PASS,

    REJECT,

    TRANSIENT_FAILURE
}
