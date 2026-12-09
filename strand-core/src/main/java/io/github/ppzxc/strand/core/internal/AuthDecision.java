package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum AuthDecision {
    PASS,

    REJECT,

    TRANSIENT_FAILURE
}
