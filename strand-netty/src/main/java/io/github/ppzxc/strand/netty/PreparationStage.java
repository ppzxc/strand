package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Identifies the stage at which connection preparation failed.
@NullMarked
public enum PreparationStage {
    CONNECTION,
    SECURITY,
    UPGRADE,
    HELLO,
    AUTHENTICATION,
    HANDLER_FACTORY
}
