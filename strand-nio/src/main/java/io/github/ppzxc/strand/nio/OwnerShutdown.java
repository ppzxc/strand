package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class OwnerShutdown {

    private static final Resource[] TASKS = {
        Resource.HANDLER_TASKS, Resource.FACTORY_TASKS, Resource.AUTHENTICATION_TASKS, Resource.RESOLVE_TASKS
    };

    private final Executor executor;
    private final OwnerBudgets owner;
    private final @Nullable UnreleasedHandlers unreleased;
    private final long graceNanos;
    private final long deadlineNanos;
    private final LongSupplier clock;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Set<NioStrandConnection> connections = new LinkedHashSet<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private boolean shuttingDown;
    private long startedAt;
    private long changeVersion;

    private final ResultCompletion<ShutdownResult> shutdownResult;
    private final CompletableFuture<@Nullable Void> stopped = new CompletableFuture<>();
    private final CompletableFuture<@Nullable Void> terminationFuture = new CompletableFuture<>();

    OwnerShutdown(
            final Executor executor,
            final OwnerBudgets owner,
            final @Nullable UnreleasedHandlers unreleased,
            final long graceNanos,
            final long deadlineNanos,
            final LongSupplier clock,
            final ObservationBudget shutdownBudget,
            final ObservationBudget ownerBudget) {
        this.executor = executor;
        this.owner = owner;
        this.unreleased = unreleased;
        this.graceNanos = graceNanos;
        this.deadlineNanos = deadlineNanos;
        this.clock = clock;
        this.shutdownResult = new ResultCompletion<>(executor, shutdownBudget, ownerBudget);
        owner.onRelease(this::poke);
        if (unreleased != null) {
            unreleased.onRemove(this::poke);
        }
    }

    boolean accepting() {
        lock.lock();
        try {
            return !shuttingDown;
        } finally {
            lock.unlock();
        }
    }

    boolean register(final NioStrandConnection connection) {
        boolean registered = false;
        lock.lock();
        try {
            if (!shuttingDown) {
                connections.add(connection);
                registered = true;
            }
        } finally {
            lock.unlock();
        }
        return registered;
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "The dependent stage only signals shutdown progress; the original listener stage remains owned by Listener.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    boolean register(final Listener listener) {
        boolean registered = false;
        lock.lock();
        try {
            if (!shuttingDown) {
                listeners.removeIf(known -> known.terminated().isDone());
                listeners.add(listener);
                registered = true;
            }
        } finally {
            lock.unlock();
        }
        if (registered) {
            listener.terminated().thenRun(this::poke);
        }
        return registered;
    }

    void unregister(final NioStrandConnection connection) {
        lock.lock();
        try {
            connections.remove(connection);
            signalChange();
        } finally {
            lock.unlock();
        }
    }

    private void poke() {
        lock.lock();
        try {
            signalChange();
        } finally {
            lock.unlock();
        }
    }

    private void signalChange() {
        changeVersion++;
        changed.signalAll();
    }

    CompletionStage<@Nullable Void> shutdown() {
        final List<NioStrandConnection> toClose = new ArrayList<>();
        final List<Listener> toStop = new ArrayList<>();
        final boolean first;
        lock.lock();
        try {
            first = !shuttingDown;
            if (first) {
                shuttingDown = true;

                startedAt = clock.getAsLong();
                toClose.addAll(connections);
                toStop.addAll(listeners);
            }
            signalChange();
        } finally {
            lock.unlock();
        }
        if (first) {
            toStop.forEach(Listener::close);
            toClose.forEach(NioStrandConnection::shutdownClose);
            final Thread thread = new Thread(new ShutdownLoop()::supervise, "strand-nio-shutdown");
            thread.setDaemon(true);
            thread.start();
        }
        return stopped.thenApply(done -> null);
    }

    Result<ShutdownResult> result() {
        return shutdownResult;
    }

    CompletionStage<@Nullable Void> terminated() {
        return terminationFuture.thenApply(done -> null);
    }

    private final class ShutdownLoop {
        private boolean aborted;
        private boolean resultFixed;
        private boolean interrupted;
        private final AtomicBoolean done = new AtomicBoolean();
        private final AtomicBoolean again = new AtomicBoolean();
        private Optional<ShutdownResult> fix = Optional.empty();

        private ShutdownLoop() {
            aborted = false;
        }

        private void supervise() {
            final long graceAt = Saturating.add(startedAt, graceNanos);
            final long deadlineAt = Saturating.add(startedAt, deadlineNanos);
            final List<NioStrandConnection> toAbort = new ArrayList<>();
            boolean running = true;
            while (running) {
                toAbort.clear();
                observe(toAbort, graceAt, deadlineAt);
                if (!again.get()) {
                    if (!toAbort.isEmpty()) {
                        toAbort.forEach(NioStrandConnection::shutdownAbort);
                    }
                    if (fix.isPresent()) {
                        resultFixed = true;
                        publish(fix.get());
                    }
                    if (done.get()) {
                        dispatch(() -> terminationFuture.complete(null));
                        running = false;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void observe(final List<NioStrandConnection> toAbort, final long graceAt, final long deadlineAt) {
            fix = Optional.empty();
            done.set(false);
            again.set(false);
            lock.lock();
            try {
                final long observedChange = changeVersion;
                if (isTerminated()) {
                    done.set(true);
                    if (!resultFixed) {
                        fix = Optional.of(ShutdownResult.completed());
                    }
                } else {
                    chooseWait(toAbort, graceAt, deadlineAt, observedChange);
                }
            } finally {
                lock.unlock();
            }
        }

        private void chooseWait(
                final List<NioStrandConnection> toAbort,
                final long graceAt,
                final long deadlineAt,
                final long observedChange) {
            final long now = clock.getAsLong();
            if (!aborted && now - graceAt >= 0) {
                aborted = true;
                toAbort.addAll(connections);
            } else if (!resultFixed && now - deadlineAt >= 0) {
                fix = Optional.of(ShutdownResult.deadlineExceeded(remaining()));
            } else {
                final boolean hasDeadline = !aborted || !resultFixed;
                final long wakeAt =
                        Math.min(aborted ? Long.MAX_VALUE : graceAt, resultFixed ? Long.MAX_VALUE : deadlineAt);
                interrupted |= await(observedChange, hasDeadline, wakeAt);
                again.set(true);
            }
        }

        @SuppressFBWarnings(
                value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                justification = "The injected clock and change version decide expiry after each condition wakeup.")
        @PolicyException(
                rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
                reason = "System-clock wait remainder must not replace expiry checks against the injected clock.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean await(final long observedChange, final boolean hasDeadline, final long wakeAt) {
            boolean waitInterrupted = false;
            while (changeVersion == observedChange) {
                final long nanos = hasDeadline ? wakeAt - clock.getAsLong() : Long.MAX_VALUE;
                if (hasDeadline && nanos <= 0) {
                    break;
                }
                try {
                    if (nanos == Long.MAX_VALUE) {
                        changed.await();
                    } else {
                        changed.awaitNanos(nanos);
                    }
                } catch (InterruptedException e) {
                    waitInterrupted = true;
                    break;
                }
            }
            return waitInterrupted;
        }

        private void publish(final ShutdownResult fixed) {
            shutdownResult.complete(fixed);
            dispatch(this::completeStopped);
        }

        private void completeStopped() {
            final ShutdownResult fixed = shutdownResult.resultNow();
            if (fixed.kind() == ShutdownKind.COMPLETED) {
                stopped.complete(null);
            } else {
                stopped.completeExceptionally(new ShutdownDeadlineExceededException(fixed));
            }
        }

        private void dispatch(final Runnable action) {
            StageCompletion.complete(executor, action, deadlineNanos);
        }

        private boolean isTerminated() {
            boolean terminated = connections.isEmpty();
            for (final Listener listener : listeners) {
                if (!terminated) {
                    break;
                }
                terminated = listener.terminated().isDone();
            }
            for (final Resource task : TASKS) {
                if (!terminated) {
                    break;
                }
                terminated = owner.current(task) == 0;
            }
            return terminated && (unreleased == null || unreleased.size() == 0);
        }

        @SuppressWarnings("PMD.UseConcurrentHashMap")
        @PolicyException(
                rule = "PMD.UseConcurrentHashMap",
                reason = "This map is local to one call and never shared across threads.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private Map<Resource, Long> remaining() {
            final Map<Resource, Long> counts = new EnumMap<>(Resource.class);
            put(counts, Resource.TRANSPORTS, connections.size());
            long openListeners = 0;
            for (final Listener listener : listeners) {
                if (!listener.terminated().isDone()) {
                    openListeners++;
                }
            }
            put(counts, Resource.LISTENERS, openListeners);
            for (final Resource task : TASKS) {
                put(counts, task, owner.current(task));
            }
            put(counts, Resource.UNRELEASED_HANDLERS, unreleased == null ? 0 : unreleased.size());
            return counts;
        }

        private void put(final Map<Resource, Long> into, final Resource resource, final long count) {
            if (count > 0) {
                into.put(resource, count);
            }
        }
    }
}
