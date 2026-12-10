package io.github.ppzxc.strand.test.integration.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ToggleExecutor implements Executor {
    private final Executor delegate;
    private final List<Runnable> stalledTasks = new ArrayList<>();
    private final AtomicBoolean rejects = new AtomicBoolean();
    private final ReentrantLock lock = new ReentrantLock();
    private boolean stalledState;

    ToggleExecutor(final Executor delegate) {
        this.delegate = delegate;
    }

    void rejecting(final boolean value) {
        this.rejects.set(value);
    }

    void stalled(final boolean value) {
        lock.lock();
        try {
            this.stalledState = value;
        } finally {
            lock.unlock();
        }
    }

    void releaseStalled() {
        final List<Runnable> tasks = drainStalled();
        for (final Runnable task : tasks) {
            delegate.execute(task);
        }
    }

    private List<Runnable> drainStalled() {
        lock.lock();
        try {
            stalledState = false;
            final List<Runnable> tasks = new ArrayList<>(stalledTasks);
            stalledTasks.clear();
            return tasks;
        } finally {
            lock.unlock();
        }
    }

    int stalledCount() {
        lock.lock();
        try {
            return stalledTasks.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void execute(final Runnable task) {
        if (rejects.get()) {
            throw new RejectedExecutionException("테스트가 거절한다");
        }
        if (queueIfStalled(task)) {
            return;
        }
        delegate.execute(task);
    }

    private boolean queueIfStalled(final Runnable task) {
        lock.lock();
        try {
            final boolean queue = stalledState;
            if (queue) {
                stalledTasks.add(task);
            }
            return queue;
        } finally {
            lock.unlock();
        }
    }
}
