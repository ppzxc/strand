package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

@NullMarked
interface EngineCommand {
    void execute(EnginePrep.LoopEvents loop);

    void abandon();
}
