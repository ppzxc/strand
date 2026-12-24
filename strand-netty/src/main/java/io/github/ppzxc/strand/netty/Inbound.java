package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.io.IOException;

@SuppressWarnings("PMD.LoosePackageCoupling")
interface Inbound {
    void offer(byte[] plain);

    void process() throws IOException;

    boolean hasBufferedBytes();

    boolean hasPendingInput();

    PreparationStage stageAfterSecurity();

    boolean upgraded();

    void release();

    default void takeDecrypted(final TlsPipe tls) {
        byte[] plain = tls.pollPlain();
        while (plain != null) {
            offer(plain);
            plain = tls.pollPlain();
        }
    }
}
