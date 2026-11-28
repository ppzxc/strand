package io.github.ppzxc.strand.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Completes a result and dispatches its registered observations.
public final class ResultCompletion<T> implements Result<T> {
    private final Executor defaultExecutor;
    private final ObservationBudget connectionBudget;
    private final ObservationBudget ownerBudget;
    private final @Nullable ObservationBudget dedicated;
    private final List<Consumer<T>> listeners = new ArrayList<>();
    private @Nullable T value;
    private boolean done;

    /// Creates a result using connection and owner observation budgets.
    public ResultCompletion(
            final Executor defaultExecutor,
            final ObservationBudget connectionBudget,
            final ObservationBudget ownerBudget) {
        this(defaultExecutor, connectionBudget, ownerBudget, null);
    }

    /// Creates a result with optional dedicated observation capacity.
    public ResultCompletion(
            final Executor defaultExecutor,
            final ObservationBudget connectionBudget,
            final ObservationBudget ownerBudget,
            final @Nullable ObservationBudget dedicated) {
        this.defaultExecutor = Objects.requireNonNull(defaultExecutor);
        this.connectionBudget = Objects.requireNonNull(connectionBudget);
        this.ownerBudget = Objects.requireNonNull(ownerBudget);
        this.dedicated = dedicated;
    }

    private @Nullable Runnable reserve() {
        final ObservationBudget slot = dedicated;
        if (slot != null && slot.acquire()) {
            return slot::release;
        }
        if (!connectionBudget.acquire()) return null;
        if (ownerBudget.acquire()) {
            return () -> {
                ownerBudget.release();
                connectionBudget.release();
            };
        }
        connectionBudget.release();
        return null;
    }

    /// Completes the result once and returns whether this call won the completion.
    @SuppressWarnings("EmptyCatch")
    public boolean complete(final T result) {
        Objects.requireNonNull(result);
        final List<Consumer<T>> pending;
        synchronized (this) {
            if (done) return false;
            value = result;
            done = true;
            pending = new ArrayList<>(listeners);
            listeners.clear();
        }
        for (final Consumer<T> listener : pending) {
            try {
                listener.accept(result);
            } catch (Throwable ignored) {

            }
        }
        return true;
    }

    /// Returns whether the result has completed.
    @Override
    public synchronized boolean isDone() {
        return done;
    }

    /// Returns the completed value, or throws if the result is still pending.
    @Override
    public synchronized T resultNow() {
        if (!done) throw new IllegalStateException("result is not complete");
        return Objects.requireNonNull(value);
    }

    private void register(final Consumer<T> listener) {
        final T current;
        synchronized (this) {
            if (!done) {
                listeners.add(listener);
                return;
            }
            current = Objects.requireNonNull(value);
        }
        listener.accept(current);
    }

    /// Registers an observer on the default executor.
    @Override
    public Observation observe(final Consumer<? super T> observer) {
        return observe(defaultExecutor, observer);
    }

    /// Registers an observer on the given executor and returns its completion handle.
    @Override
    public Observation observe(final Executor executor, final Consumer<? super T> observer) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(observer);
        final Observation observation = new Observation();
        final Runnable release = reserve();
        if (release == null) {
            observation.finish(new ResourceExhaustedException(Resource.OBSERVATIONS));
            return observation;
        }
        register(result -> {
            try {
                executor.execute(() -> {
                    try {
                        observer.accept(result);
                        observation.finish(null);
                    } catch (Throwable error) {
                        observation.finish(error);
                    } finally {
                        release.run();
                    }
                });
            } catch (Throwable error) {
                observation.finish(error);
                release.run();
            }
        });
        return observation;
    }

    /// Allows a listener registration to be cancelled while the result is pending.
    public interface Listening {

        void cancel();
    }

    /// Registers a synchronous listener and returns a handle that can cancel it.
    @SuppressWarnings("EmptyCatch")
    public Listening listen(final Consumer<? super T> listener) {
        Objects.requireNonNull(listener);
        final Runnable release = reserve();
        if (release == null) throw new ResourceExhaustedException(Resource.OBSERVATIONS);
        final Consumer<T> registered = result -> {
            try {
                listener.accept(result);
            } catch (Throwable ignored) {

            } finally {
                release.run();
            }
        };
        register(registered);
        return () -> {
            final boolean removed;
            synchronized (this) {
                removed = listeners.remove(registered);
            }
            if (removed) release.run();
        };
    }

    /// Returns a completion stage whose listener runs on the given executor.
    @Override
    @SuppressWarnings("FutureReturnValueIgnored")
    public CompletionStage<T> toCompletionStage(final Executor executor) {
        Objects.requireNonNull(executor);
        final CompletableFuture<T> future = new CompletableFuture<>();
        final Runnable release = reserve();
        if (release == null) {
            future.completeExceptionally(new ResourceExhaustedException(Resource.OBSERVATIONS));
            return future;
        }
        final Consumer<T> listener = result -> {
            try {
                executor.execute(() -> {
                    try {
                        future.complete(result);
                    } finally {
                        release.run();
                    }
                });
            } catch (Throwable error) {
                future.completeExceptionally(error);
                release.run();
            }
        };
        register(listener);
        future.whenComplete((value, error) -> {
            if (future.isCancelled()) {
                final boolean removed;
                synchronized (this) {
                    removed = listeners.remove(listener);
                }
                if (removed) release.run();
            }
        });
        return future;
    }
}
