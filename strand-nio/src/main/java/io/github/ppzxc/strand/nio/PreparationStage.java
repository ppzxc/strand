package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Identifies a stage in connection preparation. */
@NullMarked
public enum PreparationStage {
    CONNECTION,

    SECURITY,

    HELLO,

    AUTHENTICATION,

    HANDLER_FACTORY
}
