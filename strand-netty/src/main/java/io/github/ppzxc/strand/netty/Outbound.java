package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CloseReason;
import java.io.IOException;

interface Outbound {
    boolean write() throws IOException;

    boolean pending();

    boolean writingNow();

    boolean isWriting(long streamId);

    boolean finishClose(CloseReason reason) throws IOException;

    void release();
}
