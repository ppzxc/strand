package io.github.ppzxc.strand.netty;

interface LoopCommand {
    void execute(ConnectionEngine.EngineLoop loop);

    void abandon();
}
