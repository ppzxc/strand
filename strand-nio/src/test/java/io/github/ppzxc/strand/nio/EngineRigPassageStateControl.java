package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally controls NIO in-memory passage state at the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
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
