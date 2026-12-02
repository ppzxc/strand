package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

/** Runs submitted tasks one at a time on a backing executor. */
@NullMarked
public final class SerialExecutor implements Executor {
    private final Executor backing;
    private final Deque<Runnable> queue = new ArrayDeque<>();
    private final ReentrantLock lock = new ReentrantLock();
    private boolean scheduled;

    public SerialExecutor(final Executor backing) {
        this.backing = Objects.requireNonNull(backing);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Backing executor rejection must roll back the scheduled flag and queued task before the original failure propagates.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    public void execute(final Runnable task) {
        Objects.requireNonNull(task);

        lock.lock();
        try {
            queue.add(task);
            if (!scheduled) {

                scheduled = true;
                try {
                    backing.execute(this::drain);
                } catch (RuntimeException | Error e) {
                    scheduled = false;
                    queue.remove(task);
                    throw e;
                }
            }
        } finally {
            lock.unlock();
        }
    }

    int queuedTasks() {
        lock.lock();
        try {
            return queue.size();
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings({"EmptyCatch", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Each task failure is isolated so the serial executor continues draining later queued tasks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Each queued task failure must be contained so later tasks still run on the serial executor.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void drain() {
        for (; ; ) {
            final Runnable task;
            lock.lock();
            try {
                task = queue.poll();
                if (task == null) {
                    scheduled = false;
                    return;
                }
            } finally {
                lock.unlock();
            }
            try {
                task.run();
            } catch (RuntimeException | Error ignored) {

            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A probe rejected by the executor must become the documented illegal-executor failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static void requireNotDirect(final Executor executor) {
        final Thread caller = Thread.currentThread();
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        try {
            executor.execute(() -> ranOn.compareAndSet(null, Thread.currentThread()));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("실행기가 확인 작업을 받지 않는다", e);
        }
        if (caller.equals(ranOn.get())) {
            throw new IllegalArgumentException("호출 스레드에서 바로 실행하는 실행기는 지원하지 않는다");
        }
    }
}
