package io.github.ppzxc.strand.netty.internal;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ExecutorHarness implements Executor, AutoCloseable {
    private final ExecutorService delegate;

    private ExecutorHarness(final ExecutorService delegate) {
        this.delegate = delegate;
    }

    static ExecutorHarness singleThreaded() {
        return new ExecutorHarness(Executors.newSingleThreadExecutor());
    }

    static ExecutorHarness fixed(final int threads) {
        return new ExecutorHarness(Executors.newFixedThreadPool(threads));
    }

    @Override
    public void execute(final Runnable task) {
        delegate.execute(task);
    }

    @Override
    public void close() {
        delegate.shutdownNow();
    }
}
