package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Describes whether strand shutdown completed or exceeded its deadline. */
@NullMarked
public enum ShutdownKind {
    COMPLETED,
    DEADLINE_EXCEEDED
}
