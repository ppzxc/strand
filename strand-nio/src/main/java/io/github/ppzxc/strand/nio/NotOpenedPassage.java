package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@NullMarked
final class NotOpenedPassage implements Passage {
    static final NotOpenedPassage INSTANCE = new NotOpenedPassage();

    private NotOpenedPassage() {}

    @Override
    public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
        return Inbound.none();
    }

    @Override
    public int writeBytes(byte[] bytes, int offset, int length) {
        return 0;
    }

    @Override
    public void wakeup() {
        // The not-opened passage has no transport to wake.
    }

    @Override
    public void close() {
        // The not-opened passage owns no resource to close.
    }
}
