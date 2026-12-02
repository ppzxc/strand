package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.ShutdownDeadlineExceededException;
import io.github.ppzxc.strand.api.ShutdownKind;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Shutdown progress reads owner-scoped task usage from netty.internal owner budgets.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class OwnerShutdown {
    private static final Resource[] TASKS = {
        Resource.HANDLER_TASKS, Resource.FACTORY_TASKS, Resource.AUTHENTICATION_TASKS, Resource.RESOLVE_TASKS
    };

    private final OwnerBudgets owner;
    private final @Nullable UnreleasedHandlers unreleased;
    private final long graceNanos;
    private final long deadlineNanos;
    private final LongSupplier clock;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Set<NettyStrandConnection> connections = new LinkedHashSet<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private boolean shuttingDown;
    private long startedAt;
    private long changeVersion;

    private final ResultCompletion<ShutdownResult> shutdownResult;
    private final Promise<@Nullable Void> stopped;
    private final Promise<@Nullable Void> terminatedPromise;

    OwnerShutdown(
            final Executor executor,
            final OwnerBudgets owner,
            final @Nullable UnreleasedHandlers unreleased,
            final long graceNanos,
            final long deadlineNanos,
            final LongSupplier clock,
            final ObservationBudget shutdownBudget,
            final ObservationBudget ownerBudget,
            final EventLoop loop) {
        this.owner = owner;
        this.unreleased = unreleased;
        this.graceNanos = graceNanos;
        this.deadlineNanos = deadlineNanos;
        this.clock = clock;
        this.shutdownResult = new ResultCompletion<>(executor, shutdownBudget, ownerBudget);
        final Promise<@Nullable Void> stoppedPromise = new DefaultPromise<>(loop);
        stoppedPromise.setUncancellable();
        this.stopped = stoppedPromise;
        final Promise<@Nullable Void> terminatedPromise = new DefaultPromise<>(loop);
        terminatedPromise.setUncancellable();
        this.terminatedPromise = terminatedPromise;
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

    boolean register(final NettyStrandConnection connection) {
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
                    "The termination callback is registered only to wake shutdown progress; the dependent future is not part of the lifecycle API.",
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

    void unregister(final NettyStrandConnection connection) {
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

    Future<@Nullable Void> shutdown() {
        final List<NettyStrandConnection> toClose = new ArrayList<>();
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
            toClose.forEach(NettyStrandConnection::shutdownClose);
            final long graceAt = Saturating.add(startedAt, graceNanos);
            final long deadlineAt = Saturating.add(startedAt, deadlineNanos);
            final Thread thread = new Thread(new Supervisor(graceAt, deadlineAt)::run, "strand-netty-shutdown");
            thread.setDaemon(true);
            thread.start();
        }
        return stopped;
    }

    Result<ShutdownResult> result() {
        return shutdownResult;
    }

    Future<@Nullable Void> terminated() {
        return terminatedPromise;
    }

    private final class Supervisor {
        private final long graceAt;
        private final long deadlineAt;

        private Supervisor(final long graceAt, final long deadlineAt) {
            this.graceAt = graceAt;
            this.deadlineAt = deadlineAt;
        }

        private void run() {
            boolean aborted = false;
            boolean resultFixed = false;
            boolean interrupted = false;
            for (; ; ) {
                final Observation observation = observe(aborted, resultFixed, graceAt, deadlineAt);
                aborted = observation.aborted;
                interrupted |= observation.interrupted;
                observation.abortConnections();
                if (observation.fixedResult != null) {
                    resultFixed = true;
                    shutdownResult.complete(observation.fixedResult);
                    completeStopped();
                }
                if (observation.done) {
                    terminatedPromise.trySuccess(null);
                    break;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private Observation observe(
                final boolean aborted, final boolean resultFixed, final long graceAt, final long deadlineAt) {
            lock.lock();
            try {
                return isTerminated()
                        ? terminatedNow(resultFixed, aborted)
                        : pending(aborted, resultFixed, graceAt, deadlineAt);
            } finally {
                lock.unlock();
            }
        }

        private Observation terminatedNow(final boolean resultFixed, final boolean aborted) {
            final Observation observation;
            if (resultFixed) {
                observation = Observation.alreadyFixed(aborted);
            } else {
                observation = Observation.finished(ShutdownResult.completed(), aborted);
            }
            return observation;
        }

        private Observation pending(
                final boolean aborted, final boolean resultFixed, final long graceAt, final long deadlineAt) {
            final long now = clock.getAsLong();
            final long observedChange = changeVersion;
            final Observation observation;
            if (!aborted && now - graceAt >= 0) {
                observation = Observation.abort(new ArrayList<>(connections));
            } else if (!resultFixed && now - deadlineAt >= 0) {
                observation = Observation.fix(ShutdownResult.deadlineExceeded(remaining()), aborted);
            } else {
                final boolean hasDeadline = !aborted || !resultFixed;
                final long wakeAt =
                        Math.min(aborted ? Long.MAX_VALUE : graceAt, resultFixed ? Long.MAX_VALUE : deadlineAt);
                observation = Observation.waited(aborted, await(observedChange, hasDeadline, wakeAt));
            }
            return observation;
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
            boolean interrupted = false;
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
                    interrupted = true;
                    break;
                }
            }
            return interrupted;
        }

        private void completeStopped() {
            final ShutdownResult fixed = shutdownResult.resultNow();
            if (fixed.kind() == ShutdownKind.COMPLETED) {
                stopped.trySuccess(null);
            } else {
                stopped.tryFailure(new ShutdownDeadlineExceededException(fixed));
            }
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
                reason = "The resource summary map is local to this single shutdown-state check.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private Map<Resource, Long> remaining() {
            final Map<Resource, Long> remaining = new EnumMap<>(Resource.class);
            put(remaining, Resource.TRANSPORTS, connections.size());
            long openListeners = 0;
            for (final Listener listener : listeners) {
                if (!listener.terminated().isDone()) {
                    openListeners++;
                }
            }
            put(remaining, Resource.LISTENERS, openListeners);
            for (final Resource task : TASKS) {
                put(remaining, task, owner.current(task));
            }
            put(remaining, Resource.UNRELEASED_HANDLERS, unreleased == null ? 0 : unreleased.size());
            return remaining;
        }

        private void put(final Map<Resource, Long> into, final Resource resource, final long count) {
            if (count > 0) {
                into.put(resource, count);
            }
        }
    }

    private static final class Observation {
        private final boolean done;
        private final @Nullable ShutdownResult fixedResult;
        private final @Nullable List<NettyStrandConnection> toAbort;
        private final boolean aborted;
        private final boolean interrupted;

        private Observation(
                final boolean done,
                final @Nullable ShutdownResult fix,
                final @Nullable List<NettyStrandConnection> toAbort,
                final boolean aborted,
                final boolean interrupted) {
            this.done = done;
            this.fixedResult = fix;
            this.toAbort = toAbort;
            this.aborted = aborted;
            this.interrupted = interrupted;
        }

        private static Observation alreadyFixed(final boolean aborted) {
            return new Observation(true, null, null, aborted, false);
        }

        private static Observation finished(final ShutdownResult fix, final boolean aborted) {
            return new Observation(true, fix, null, aborted, false);
        }

        private static Observation abort(final List<NettyStrandConnection> toAbort) {
            return new Observation(false, null, toAbort, true, false);
        }

        private static Observation fix(final ShutdownResult fix, final boolean aborted) {
            return new Observation(false, fix, null, aborted, false);
        }

        private static Observation waited(final boolean aborted, final boolean interrupted) {
            return new Observation(false, null, null, aborted, interrupted);
        }

        private void abortConnections() {
            if (toAbort != null) {
                toAbort.forEach(NettyStrandConnection::shutdownAbort);
            }
        }
    }
}
