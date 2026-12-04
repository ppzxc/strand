package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@NullMarked
final class EngineRigPassageStateControl {
    private final InMemoryPassage passage;

    EngineRigPassageStateControl(final InMemoryPassage passage) {
        this.passage = passage;
    }

    long awaitCalls() {
        return passage.awaitCalls();
    }

    void shutdownOutput() {
        passage.shutdownOutput();
    }

    void close() {
        passage.close();
    }

    void wakeup() {
        passage.wakeup();
    }

    void mute() {
        passage.mute();
    }

    void holdDeliveries() {
        passage.holdDeliveries();
    }

    void releaseDeliveries() {
        passage.releaseDeliveries();
    }

    long lastAwaitTimeoutMs() {
        return passage.lastAwaitTimeoutMs();
    }
}
