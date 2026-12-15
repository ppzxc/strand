package io.github.ppzxc.strand.nio;

interface EngineCommand {
    void execute(EnginePrep.LoopEvents loop);

    void abandon();
}
