package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;

/// Runs submitted tasks one at a time over an executor.
@NullMarked
public final class SerialExecutor implements Executor {
    private final Executor backing;
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private boolean scheduled;

    public SerialExecutor(final Executor backing) {
        this.backing = Objects.requireNonNull(backing);
    }

    @Override
    public void execute(final Runnable task) {
        Objects.requireNonNull(task);
        synchronized (this) {
            queue.add(task);
            if (!scheduled) {
                scheduled = true;
                try {
                    final Thread submitter = Thread.currentThread();
                    backing.execute(() -> drain(submitter));
                } catch (RuntimeException | Error e) {
                    scheduled = false;
                    queue.remove(task);
                    throw e;
                }
            }
        }
    }

    synchronized int queuedTasks() {
        return queue.size();
    }

    @SuppressWarnings({"EmptyCatch", "PMD.CompareObjectsWithEquals"})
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
    private void drain(final Thread submitter) {
        if (Thread.currentThread() == submitter) {
            throw new RejectedExecutionException("실행기가 제출 스레드에서 바로 실행했다");
        }
        for (; ; ) {
            final Runnable task;
            synchronized (this) {
                task = queue.poll();
                if (task == null) {
                    scheduled = false;
                    return;
                }
            }
            try {
                task.run();
            } catch (Throwable ignored) {
            }
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "Direct execution is detected by comparing the exact caller Thread instance.",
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
