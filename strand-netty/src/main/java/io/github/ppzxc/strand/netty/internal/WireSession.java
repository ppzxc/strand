package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;

public interface WireSession {
    void start() throws IOException;

    void sendClose(int status);

    boolean closeSent();

    void release();
}
