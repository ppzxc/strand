package io.github.ppzxc.strand.nio.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class InMemoryPassage extends InMemoryControls implements Passage {

    public static final class PassagePair {
        private final InMemoryPassage firstPassage;
        private final InMemoryPassage secondPassage;

        private PassagePair(final InMemoryPassage first, final InMemoryPassage second) {
            this.firstPassage = first;
            this.secondPassage = second;
        }

        @SuppressWarnings("EI_EXPOSE_REP")
        @PolicyException(
                rule = "EI_EXPOSE_REP",
                reason = "The pair exposes this mutable endpoint so tests can drive its connected in-memory channel.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public InMemoryPassage first() {
            return firstPassage;
        }

        @SuppressWarnings("EI_EXPOSE_REP")
        @PolicyException(
                rule = "EI_EXPOSE_REP",
                reason = "The pair exposes this mutable endpoint so tests can drive its connected in-memory channel.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public InMemoryPassage second() {
            return secondPassage;
        }
    }

    private InMemoryPassage(final boolean messages) {
        super(messages);
    }

    private static PassagePair connected(final boolean messages) {
        final InMemoryPassage first = new InMemoryPassage(messages);
        final InMemoryPassage second = new InMemoryPassage(messages);
        first.setPeer(second);
        second.setPeer(first);
        return new PassagePair(first, second);
    }

    public static PassagePair streams() {
        return connected(false);
    }

    public static PassagePair messages() {
        return connected(true);
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        lock.lock();
        try {
            return new Waiter().await(timeoutMs, waitForRead, waitForWrite);

        } finally {
            lock.unlock();
        }
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        final Writer writer = new Writer();
        final int accepted = writer.accept(bytes, offset, length);
        if (writer.deliver) {
            writer.send();
        }
        return accepted;
    }

    @CanIgnoreReturnValue
    public InMemoryPassage manualTime() {
        lock.lock();
        try {
            manualClock = true;

        } finally {
            lock.unlock();
        }
        return this;
    }

    @Override
    public void wakeup() {
        lock.lock();
        try {
            activityCount++;
            woken = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    @Override
    public void shutdownOutput() {
        lock.lock();
        try {
            if (closed || outputShutdown) {
                return;
            }
            outputShutdown = true;

        } finally {
            lock.unlock();
        }
        peer.deliver(Inbound.end());
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
        peer.deliver(Inbound.end());
    }

    public static void awaitQuiescence(final InMemoryPassage... passages) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        final long[] before = new long[passages.length];
        while (System.nanoTime() < limit) {
            boolean allParked = true;
            for (int i = 0; i < passages.length; i++) {
                before[i] = passages[i].activity();
                allParked &= passages[i].parked();
            }
            boolean stable = allParked;
            for (int i = 0; stable && i < passages.length; i++) {
                stable = passages[i].activity() == before[i];
            }
            if (stable) {
                return;
            }
            LockSupport.parkNanos(50_000L);
        }
        throw new IllegalStateException("통로가 가라앉지 않았다");
    }

    private final class Waiter {
        private Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
                throws IOException {
            awaitCallCount++;
            if (timeoutMs != 0) {
                lastTimeoutMs = timeoutMs;
            }
            activityCount++;
            final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(timeoutMs, 0));
            final Inbound early = waitWhile(timeoutMs, waitForRead, waitForWrite, deadline);
            final Inbound result;
            if (early != null) {
                result = early;
            } else {
                result = afterWait(waitForRead);
            }
            return result;
        }

        private Inbound afterWait(final boolean waitForRead) {
            activityCount++;
            final Inbound result;
            if (waitForRead && readable()) {
                result = inbox.poll();
            } else {
                woken = false;
                result = Inbound.none();
            }
            return result;
        }

        private @Nullable Inbound waitWhile(
                final long timeoutMs, final boolean waitForRead, final boolean waitForWrite, final long deadline)
                throws IOException {
            Inbound early = null;
            while (early == null && stillBlocked(waitForRead, waitForWrite)) {
                early = waitOnce(timeoutMs, waitForRead, waitForWrite, deadline);
            }
            return early;
        }

        private boolean stillBlocked(final boolean waitForRead, final boolean waitForWrite) {
            return !(waitForRead && readable()) && !(waitForWrite && writeLimitBytes > 0) && !woken;
        }

        private @Nullable Inbound waitOnce(
                final long timeoutMs, final boolean waitForRead, final boolean waitForWrite, final long deadline)
                throws IOException {
            if (closed) {
                throw new IOException("닫힌 통로");
            }
            try {
                return oneWait(timeoutMs, waitForRead, waitForWrite, deadline);
            } catch (InterruptedException e) {
                park.waiting = false;
                Thread.currentThread().interrupt();
                throw new IOException("기다리다 중단됨", e);
            }
        }

        private @Nullable Inbound oneWait(
                final long timeoutMs, final boolean waitForRead, final boolean waitForWrite, final long deadline)
                throws InterruptedException {
            if (manualClock && timeoutMs == 0) {
                return Inbound.none();
            }
            if (manualClock) {
                return parkManual(waitForRead, waitForWrite);
            }
            if (timeoutMs < 0) {
                return waitIndefinitely();
            }
            return waitDeadline(deadline);
        }

        @SuppressFBWarnings(
                value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                justification =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.")
        @PolicyException(
                rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                reason =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private @Nullable Inbound parkManual(final boolean waitForRead, final boolean waitForWrite)
                throws InterruptedException {
            park.waiting = true;
            park.read = waitForRead;
            park.write = waitForWrite;
            changed.await();
            park.waiting = false;
            return null;
        }

        @SuppressFBWarnings(
                value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                justification =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.")
        @PolicyException(
                rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                reason =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private @Nullable Inbound waitIndefinitely() throws InterruptedException {
            changed.await();
            return null;
        }

        @SuppressFBWarnings(
                value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                justification =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.")
        @PolicyException(
                rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                reason =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private @Nullable Inbound waitDeadline(final long deadline) throws InterruptedException {
            return waitRemaining(deadline - System.nanoTime());
        }

        @SuppressFBWarnings(
                value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                justification =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.")
        @PolicyException(
                rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                reason =
                        "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private @Nullable Inbound waitRemaining(final long remainingNanos) throws InterruptedException {
            if (remainingNanos <= 0) {
                return Inbound.none();
            }
            changed.awaitNanos(remainingNanos);
            return null;
        }
    }

    private final class Writer {
        private byte[] slice = new byte[0];
        private byte[] whole = new byte[0];
        private boolean deliver;
        private boolean complete;

        private int accept(final byte[] bytes, final int offset, final int length) throws IOException {
            lock.lock();
            try {
                refuseClosed();
                return locked(bytes, offset, length);

            } finally {
                lock.unlock();
            }
        }

        private void refuseClosed() throws IOException {
            if (closed || outputShutdown) {
                throw new IOException("닫힌 통로");
            }
            if (failingWrites) {
                throw new IOException("쓰기 실패");
            }
        }

        private int locked(final byte[] bytes, final int offset, final int length) {
            final int accepted;
            if (muted) {
                accepted = length;
            } else {
                accepted = store(bytes, offset, length);
            }
            return accepted;
        }

        private int store(final byte[] bytes, final int offset, final int length) {
            return keepLimited(bytes, offset, length, (int) Math.min(length, writeLimitBytes));
        }

        private int keepLimited(final byte[] bytes, final int offset, final int length, final int accepted) {
            if (accepted == 0) {
                return 0;
            }
            keep(bytes, offset, accepted, length);
            return slice.length;
        }

        private void keep(final byte[] bytes, final int offset, final int accepted, final int length) {
            if (writeLimitBytes != UNLIMITED) {
                writeLimitBytes -= accepted;
            }
            slice = Arrays.copyOfRange(bytes, offset, offset + accepted);
            writtenBuffer.write(slice, 0, slice.length);
            partial = concat(partial, slice);
            if (accepted == length) {
                whole = partial;
                partial = new byte[0];
                writtenMessages.add(whole.clone());
                complete = true;
            }
            deliver = true;
        }

        private void send() {
            if (messageMode && complete) {
                peer.deliver(Inbound.unit(whole));
            } else if (!messageMode) {
                peer.deliver(Inbound.bytes(slice));
            }
        }
    }
}
