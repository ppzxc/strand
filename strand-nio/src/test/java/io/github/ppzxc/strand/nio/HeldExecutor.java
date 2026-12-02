package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class HeldExecutor implements Executor {
    private final Executor delegate;
    private final Queue<Runnable> held = new ArrayDeque<>();
    private final ReentrantLock heldLock = new ReentrantLock();
    private final AtomicBoolean holding = new AtomicBoolean();
    private final AtomicInteger delegated = new AtomicInteger();

    HeldExecutor(final Executor delegate) {
        this.delegate = delegate;
    }

    int delegatedCount() {
        return delegated.get();
    }

    @Override
    public void execute(final Runnable task) {
        if (holding.get()) {
            heldLock.lock();
            try {
                held.add(task);
            } finally {
                heldLock.unlock();
            }
        } else {
            delegated.incrementAndGet();
            boolean submitted = false;
            final AtomicBoolean completed = new AtomicBoolean();
            try {
                delegate.execute(() -> {
                    try {
                        task.run();
                    } finally {
                        completed.set(true);
                        delegated.decrementAndGet();
                    }
                });
                submitted = true;
            } finally {
                if (!submitted && !completed.get()) {
                    delegated.decrementAndGet();
                }
            }
        }
    }

    void hold() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        OutputReferenceReturnFixture.awaitTrue(() -> delegated.get() == 0);
        holding.set(true);
    }

    void runHeld() {
        holding.set(false);
        Runnable task;
        do {
            heldLock.lock();
            try {
                task = held.poll();
            } finally {
                heldLock.unlock();
            }
            if (task != null) {
                delegate.execute(task);
            }
        } while (task != null);
    }
}
