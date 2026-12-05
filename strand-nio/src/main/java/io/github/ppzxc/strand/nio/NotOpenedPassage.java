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
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void wakeup() {}

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void close() {}
}
