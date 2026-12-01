package io.github.ppzxc.strand.nio;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ToggleExecutor implements Executor {
    private static final int CONTEXT_LIMIT = 160;

    private final Set<Integer> rejectedNumbers = ConcurrentHashMap.newKeySet();
    private final AtomicInteger submitted = new AtomicInteger();
    private final List<String> journalEntries = new CopyOnWriteArrayList<>();
    private final AtomicBoolean rejectNext = new AtomicBoolean();
    private final AtomicBoolean rejectReadySignal = new AtomicBoolean();
    final AtomicBoolean rejecting = new AtomicBoolean();
    final AtomicBoolean swallowing = new AtomicBoolean();
    final AtomicBoolean callerRuns = new AtomicBoolean();
    final AtomicInteger acceptRemaining = new AtomicInteger(Integer.MAX_VALUE);

    private final Executor delegate;

    ToggleExecutor(final Executor delegate) {
        this.delegate = delegate;
    }

    String journal() {
        return String.join("\n", journalEntries);
    }

    private static String caller() {
        final StringBuilder where = new StringBuilder();
        for (final StackTraceElement e : new Throwable().getStackTrace()) {
            final String cls = e.getClassName();
            if (cls.contains("ppzxc") && !cls.contains("AppFixture")) {
                where.append(cls.substring(cls.lastIndexOf('.') + 1))
                        .append('.')
                        .append(e.getMethodName())
                        .append(':')
                        .append(e.getLineNumber())
                        .append(' ');
                if (where.length() > CONTEXT_LIMIT) {
                    break;
                }
            }
        }
        return where.toString();
    }

    void rejectTaskNumber(final int number) {
        rejectedNumbers.add(number);
    }

    void rejectNextTask() {
        rejectNext.set(true);
    }

    void rejectNextReadyNotification() {
        rejectReadySignal.set(true);
    }

    void rejectAllTasks() {
        rejecting.set(true);
    }

    void swallowAllTasks() {
        swallowing.set(true);
    }

    void runTasksOnCaller() {
        callerRuns.set(true);
    }

    private static boolean fromReadyNotification() {
        boolean found = false;
        final StackTraceElement[] stackTrace = new Throwable().getStackTrace();
        for (int i = 0; i < stackTrace.length && !found; i++) {
            found = Objects.equals(stackTrace[i].getMethodName(), "notifyReady");
        }
        return found;
    }

    @Override
    public void execute(final Runnable task) {
        final int number = submitted.incrementAndGet();
        final boolean rejectReady = rejectReadySignal.get() && fromReadyNotification();
        final boolean reject = rejectNext.compareAndSet(true, false)
                || rejectReady
                || rejecting.get()
                || acceptRemaining.getAndDecrement() <= 0
                || rejectedNumbers.contains(number);
        journalEntries.add("#" + number + (reject ? " 거절 " : " 수락 ") + caller());
        if (reject) {
            throw new RejectedExecutionException("테스트가 거절한다");
        }
        if (swallowing.get()) {
            return;
        }
        if (callerRuns.get()) {
            task.run();
        } else {
            delegate.execute(task);
        }
    }
}
