package io.github.ppzxc.strand.nio;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AppFixtureExecutor {
    private final ExecutorService pool;
    private final ToggleExecutor executor;

    AppFixtureExecutor(final ExecutorService pool, final ToggleExecutor executor) {
        this.pool = pool;
        this.executor = executor;
    }

    Executor application() {
        return executor;
    }

    void rejectAll() {
        executor.rejectAllTasks();
    }

    void execute(final Runnable task) {
        pool.execute(task);
    }

    void rejectNumber(final int number) {
        executor.rejectTaskNumber(number);
    }

    void rejectNext() {
        executor.rejectNextTask();
    }

    void rejectReadyNotification() {
        executor.rejectNextReadyNotification();
    }

    String journal() {
        return executor.journal();
    }

    void swallowAll() {
        executor.swallowAllTasks();
    }

    void runOnCaller() {
        executor.runTasksOnCaller();
    }

    boolean poolIsShutdown() {
        return pool.isShutdown();
    }
}
