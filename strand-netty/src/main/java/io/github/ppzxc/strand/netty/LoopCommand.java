package io.github.ppzxc.strand.netty;

interface LoopCommand {
    void execute(ConnectionLoop loop);

    void abandon();
}
