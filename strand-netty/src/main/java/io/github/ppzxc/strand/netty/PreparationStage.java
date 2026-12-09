package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum PreparationStage {
    CONNECTION,
    SECURITY,
    UPGRADE,
    HELLO,
    AUTHENTICATION,
    HANDLER_FACTORY
}
