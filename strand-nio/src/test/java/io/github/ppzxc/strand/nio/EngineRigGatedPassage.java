package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test helper wraps NIO internal transport/configuration types for deterministic engine tests.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigGatedPassage implements Passage {
    private final Passage delegate;
    private final AtomicReference<@Nullable CountDownLatch> gate = new AtomicReference<>();
    private final AtomicReference<CountDownLatch> entered = new AtomicReference<>(new CountDownLatch(0));

    EngineRigGatedPassage(final Passage delegate) {
        this.delegate = delegate;
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        final CountDownLatch current = gate.get();
        if (current != null) {
            entered.get().countDown();
            try {
                current.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }
        return delegate.await(timeoutMs, waitForRead, waitForWrite);
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        return delegate.writeBytes(bytes, offset, length);
    }

    @Override
    public boolean pendingOutput() {
        return delegate.pendingOutput();
    }

    @Override
    public void wakeup() {
        delegate.wakeup();
    }

    @Override
    public void shutdownOutput() {
        delegate.shutdownOutput();
    }

    @Override
    public void close() {
        delegate.close();
    }

    void closeGate() throws InterruptedException {
        final CountDownLatch reached = new CountDownLatch(1);
        entered.set(reached);
        gate.set(new CountDownLatch(1));
        delegate.wakeup();
        if (!reached.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("전송 스레드가 문 앞에 서지 않았다");
        }
    }

    void openGate() {
        final CountDownLatch current = gate.getAndSet(null);
        if (current != null) {
            current.countDown();
        }
    }
}
