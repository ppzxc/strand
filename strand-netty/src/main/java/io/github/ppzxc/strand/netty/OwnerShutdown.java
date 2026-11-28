package io.github.ppzxc.strand.netty;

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
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class OwnerShutdown {
    private static final Resource[] TASKS = {
        Resource.HANDLER_TASKS, Resource.FACTORY_TASKS, Resource.AUTHENTICATION_TASKS, Resource.RESOLVE_TASKS
    };

    private final OwnerBudgets owner;
    private final @Nullable UnreleasedHandlers unreleased;
    private final long graceNanos;
    private final long deadlineNanos;
    private final LongSupplier clock;

    private final Object lock = new Object();
    private final Set<NettyStrandConnection> connections = new LinkedHashSet<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private boolean shuttingDown;
    private long startedAt;
    private long changeVersion;

    private final ResultCompletion<ShutdownResult> result;
    private final Promise<@Nullable Void> stopped;
    private final Promise<@Nullable Void> terminated;

    OwnerShutdown(final CommonSettings.Common common, final @Nullable UnreleasedHandlers unreleased) {
        this.owner = common.owner;
        this.unreleased = unreleased;
        this.graceNanos = common.shutdownGrace.toNanos();
        this.deadlineNanos = common.shutdownDeadline.toNanos();
        this.clock = common.nanoClock;
        this.result = new ResultCompletion<>(
                common.executor,
                new ObservationBudget(common.owner.usage(Resource.OBSERVATIONS).limit()),
                common.owner.observationBudget());
        final EventLoop loop = common.group.next();
        this.stopped = loop.newPromise();
        this.terminated = loop.newPromise();
        stopped.setUncancellable();
        terminated.setUncancellable();
        common.owner.onRelease(this::poke);
        if (unreleased != null) {
            unreleased.onRemove(this::poke);
        }
    }

    boolean accepting() {
        synchronized (lock) {
            return !shuttingDown;
        }
    }

    boolean register(final NettyStrandConnection connection) {
        synchronized (lock) {
            if (shuttingDown) {
                return false;
            }
            connections.add(connection);
            return true;
        }
    }

    @SuppressWarnings("FutureReturnValueIgnored")
    @PolicyException(
            rule = "FutureReturnValueIgnored",
            reason =
                    "The termination callback is registered only to wake shutdown progress; the dependent future is not part of the lifecycle API.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    boolean register(final Listener listener) {
        synchronized (lock) {
            if (shuttingDown) {
                return false;
            }
            listeners.removeIf(known -> known.terminated().isDone());
            listeners.add(listener);
        }
        listener.terminated().thenRun(this::poke);
        return true;
    }

    void unregister(final NettyStrandConnection connection) {
        synchronized (lock) {
            connections.remove(connection);
            signalChange();
        }
    }

    private void poke() {
        synchronized (lock) {
            signalChange();
        }
    }

    private void signalChange() {
        changeVersion++;
        lock.notifyAll();
    }

    Future<@Nullable Void> shutdown() {
        final List<NettyStrandConnection> toClose = new ArrayList<>();
        final List<Listener> toStop = new ArrayList<>();
        final boolean first;
        synchronized (lock) {
            first = !shuttingDown;
            if (first) {
                shuttingDown = true;
                startedAt = clock.getAsLong();
                toClose.addAll(connections);
                toStop.addAll(listeners);
            }
            signalChange();
        }
        if (first) {
            toStop.forEach(Listener::close);
            toClose.forEach(NettyStrandConnection::shutdownClose);
            final Thread thread = new Thread(this::supervise, "strand-netty-shutdown");
            thread.setDaemon(true);
            thread.start();
        }
        return stopped;
    }

    Result<ShutdownResult> result() {
        return result;
    }

    Future<@Nullable Void> terminated() {
        return terminated;
    }

    private void supervise() {
        final long graceAt = Saturating.add(startedAt, graceNanos);
        final long deadlineAt = Saturating.add(startedAt, deadlineNanos);
        boolean aborted = false;
        boolean resultFixed = false;
        boolean interrupted = false;
        for (; ; ) {
            List<NettyStrandConnection> toAbort = null;
            ShutdownResult fix = null;
            boolean done = false;
            synchronized (lock) {
                final long observedChange = changeVersion;
                if (isTerminated()) {
                    done = true;
                    fix = resultFixed ? null : ShutdownResult.completed();
                } else {
                    final long now = clock.getAsLong();
                    if (!aborted && now - graceAt >= 0) {
                        aborted = true;
                        toAbort = new ArrayList<>(connections);
                    } else if (!resultFixed && now - deadlineAt >= 0) {
                        fix = ShutdownResult.deadlineExceeded(remaining());
                    } else {
                        final boolean hasDeadline = !aborted || !resultFixed;
                        final long wakeAt =
                                Math.min(aborted ? Long.MAX_VALUE : graceAt, resultFixed ? Long.MAX_VALUE : deadlineAt);
                        interrupted |= await(observedChange, hasDeadline, wakeAt);
                        continue;
                    }
                }
            }
            if (toAbort != null) {
                toAbort.forEach(NettyStrandConnection::shutdownAbort);
            }
            if (fix != null) {
                resultFixed = true;
                result.complete(fix);
                completeStopped();
            }
            if (done) {
                terminated.trySuccess(null);
                break;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean await(final long observedChange, final boolean hasDeadline, final long wakeAt) {
        boolean interrupted = false;
        while (changeVersion == observedChange) {
            final long nanos = hasDeadline ? wakeAt - clock.getAsLong() : Long.MAX_VALUE;
            if (hasDeadline && nanos <= 0) {
                break;
            }
            try {
                if (nanos == Long.MAX_VALUE) {
                    lock.wait();
                } else {
                    lock.wait(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
                }
            } catch (InterruptedException e) {
                interrupted = true;
                break;
            }
        }
        return interrupted;
    }

    private void completeStopped() {
        final ShutdownResult fixed = result.resultNow();
        if (fixed.kind() == ShutdownKind.COMPLETED) {
            stopped.trySuccess(null);
        } else {
            stopped.tryFailure(new ShutdownDeadlineExceededException(fixed));
        }
    }

    private boolean isTerminated() {
        if (!connections.isEmpty()) {
            return false;
        }
        for (final Listener listener : listeners) {
            if (!listener.terminated().isDone()) {
                return false;
            }
        }
        for (final Resource task : TASKS) {
            if (owner.current(task) > 0) {
                return false;
            }
        }
        return unreleased == null || unreleased.size() == 0;
    }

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

    private static void put(final Map<Resource, Long> into, final Resource resource, final long count) {
        if (count > 0) {
            into.put(resource, count);
        }
    }
}
