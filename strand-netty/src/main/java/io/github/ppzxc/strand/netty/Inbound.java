package io.github.ppzxc.strand.netty;

import java.io.IOException;

interface Inbound {
    void offer(byte[] plain);

    void process() throws IOException;

    boolean hasBufferedBytes();

    boolean hasPendingInput();

    PreparationStage stageAfterSecurity();

    boolean upgraded();

    void release();
}
