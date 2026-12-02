package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

/// Runs submitted tasks one at a time over an executor.
@NullMarked
public final class SerialExecutor implements Executor {
    private final ReentrantLock lock = new ReentrantLock();
    private final Executor backing;
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private boolean scheduled;

    public SerialExecutor(final Executor backing) {
        this.backing = Objects.requireNonNull(backing);
    }

    @Override
    public void execute(final Runnable task) {
        Objects.requireNonNull(task);
        lock.lock();
        try {
            queue.add(task);
            if (!scheduled) {
                scheduled = true;
                boolean submitted = false;
                try {
                    final Thread submitter = Thread.currentThread();
                    backing.execute(() -> drain(submitter));
                    submitted = true;
                } finally {
                    if (!submitted) {
                        scheduled = false;
                        queue.remove(task);
                    }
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

    @SuppressWarnings({"EmptyCatch", "PMD.CompareObjectsWithEquals", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "EmptyCatch",
            reason =
                    "Each queued task is isolated so an application task failure cannot prevent later submitted tasks from running.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "Executor thread validation requires identity with the submitting Thread instance.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Each queued task is isolated so any task failure cannot prevent later submitted tasks from running.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void drain(final Thread submitter) {
        if (Thread.currentThread() == submitter) {
            throw new RejectedExecutionException("실행기가 제출 스레드에서 바로 실행했다");
        }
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
            } catch (Throwable ignored) {
            }
        }
    }

    @SuppressWarnings({"PMD.CompareObjectsWithEquals", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "Direct execution is detected by comparing the exact caller Thread instance.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Any executor rejection of the probe task means the executor cannot be used for connection work.",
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
        if (ranOn.get() == caller) {
            throw new IllegalArgumentException("호출 스레드에서 바로 실행하는 실행기는 지원하지 않는다");
        }
    }
}
