package io.github.ppzxc.strand.integration.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ToggleExecutor implements Executor {
    private final Executor delegate;
    private final List<Runnable> stalledTasks = new ArrayList<>();
    private final AtomicBoolean rejects = new AtomicBoolean();
    private boolean stalledState;

    ToggleExecutor(final Executor delegate) {
        this.delegate = delegate;
    }

    void rejecting(final boolean value) {
        this.rejects.set(value);
    }

    synchronized void stalled(final boolean value) {
        this.stalledState = value;
    }

    void releaseStalled() {
        final List<Runnable> tasks;
        synchronized (this) {
            stalledState = false;
            tasks = new ArrayList<>(stalledTasks);
            stalledTasks.clear();
        }
        for (final Runnable task : tasks) {
            delegate.execute(task);
        }
    }

    synchronized int stalledCount() {
        return stalledTasks.size();
    }

    @Override
    public void execute(final Runnable task) {
        if (rejects.get()) {
            throw new RejectedExecutionException("테스트가 거절한다");
        }
        synchronized (this) {
            if (stalledState) {
                stalledTasks.add(task);
                return;
            }
        }
        delegate.execute(task);
    }
}
