package io.github.ppzxc.strand.netty.internal;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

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
                final AtomicReference<@Nullable Thread> submitter = new AtomicReference<>(Thread.currentThread());
                try {
                    backing.execute(() -> drain(submitter));
                    submitted = true;
                } finally {
                    submitter.set(null);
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

    @SuppressWarnings({"PMD.CompareObjectsWithEquals", "PMD.AvoidCatchingGenericException"})
    private void drain(final AtomicReference<@Nullable Thread> submitter) {
        if (Thread.currentThread() == submitter.get()) {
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
                IgnoredFailure.acknowledge();
            }
        }
    }

    @SuppressWarnings({"PMD.CompareObjectsWithEquals", "PMD.AvoidCatchingGenericException"})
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
