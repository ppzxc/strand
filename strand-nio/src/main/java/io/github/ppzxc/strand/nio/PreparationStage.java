package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum PreparationStage {
    CONNECTION,

    SECURITY,

    HELLO,

    AUTHENTICATION,

    HANDLER_FACTORY
}
