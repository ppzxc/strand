package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Work the connection-owner thread runs in order. */
@NullMarked
interface EngineCommand {
    void execute(EnginePrep.LoopEvents loop);

    void abandon();
}
