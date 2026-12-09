package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

@NullMarked
public interface WireSession {
    void start() throws IOException;

    void sendClose(int status);

    boolean closeSent();

    void release();
}
