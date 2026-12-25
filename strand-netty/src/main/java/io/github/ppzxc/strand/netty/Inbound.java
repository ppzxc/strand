package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.io.EOFException;
import java.io.IOException;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
interface Inbound {
    void offer(byte[] plain);

    void process(boolean inputEnded) throws IOException;

    boolean hasPendingInput();

    PreparationStage stageAfterSecurity();

    boolean upgraded();

    void release();

    default @Nullable IOException takeDecrypted(final TlsPipe tls, final @Nullable IOException failure) {
        IOException end = failure;
        if (end == null) {
            try {
                tls.pump();
            } catch (IOException e) {
                end = e;
            }
        }
        byte[] plain = tls.pollPlain();
        while (plain != null) {
            offer(plain);
            plain = tls.pollPlain();
        }
        if (end == null && tls.peerEnded()) {
            end = new EOFException("상대가 TLS를 끝냈다");
        }
        return end;
    }
}
