package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.core.internal.CloseReason;
import java.io.IOException;
import org.jspecify.annotations.NullMarked;

/** Provides non-blocking transport operations to the NIO engine. */
@NullMarked
public interface Passage extends AutoCloseable {

    default Inbound await(final long timeoutMs) throws IOException {
        return await(timeoutMs, true, false);
    }

    Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) throws IOException;

    int writeBytes(byte[] bytes, int offset, int length) throws IOException;

    default boolean pendingOutput() {
        return false;
    }

    default void shutdownOutput(CloseReason reason) {
        shutdownOutput();
    }

    default void shutdownOutput() {
        close();
    }

    void wakeup();

    @Override
    void close();
}
