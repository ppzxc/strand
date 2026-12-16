package io.github.ppzxc.strand.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.TooManyMethods")
public final class ResultCompletion<T> implements Result<T> {
    private final ReentrantLock lock = new ReentrantLock();
    private final Executor defaultExecutor;
    private final ObservationBudget connectionBudget;
    private final ObservationBudget ownerBudget;
    private final @Nullable ObservationBudget dedicated;
    private final List<Consumer<T>> listeners = new ArrayList<>();
    private @Nullable T value;
    private boolean done;
    private final Result<T> resultView = new ResultView();

    public ResultCompletion(
            final Executor defaultExecutor,
            final ObservationBudget connectionBudget,
            final ObservationBudget ownerBudget) {
        this(defaultExecutor, connectionBudget, ownerBudget, null);
    }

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

    public Result<T> asResult() {
        return resultView;
    }

    private final class ResultView implements Result<T> {
        @Override
        public boolean isDone() {
            return ResultCompletion.this.isDone();
        }

        @Override
        public T resultNow() {
            return ResultCompletion.this.resultNow();
        }

        @Override
        public Observation observe(final Consumer<? super T> observer) {
            return ResultCompletion.this.observe(observer);
        }

        @Override
        public Observation observe(final Consumer<? super T> observer, final Executor executor) {
            return ResultCompletion.this.observe(observer, executor);
        }

        @Override
        public CompletionStage<T> toCompletionStage(final Executor executor) {
            return ResultCompletion.this.toCompletionStage(executor);
        }
    }

    @SuppressWarnings("PMD.OnlyOneReturn")
    private @Nullable Runnable reserve() {
        final ObservationBudget slot = dedicated;
        if (slot != null && slot.acquire()) {
            return slot::release;
        }
        if (!connectionBudget.acquire()) {
            return null;
        }
        if (ownerBudget.acquire()) {
            return () -> {
                ownerBudget.release();
                connectionBudget.release();
            };
        }
        connectionBudget.release();
        return null;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public boolean complete(final T result) {
        Objects.requireNonNull(result);
        final boolean completed;
        final List<Consumer<T>> pending;
        lock.lock();
        try {
            completed = !done;
            if (completed) {
                value = result;
                done = true;
                pending = new ArrayList<>(listeners);
                listeners.clear();
            } else {
                pending = Collections.emptyList();
            }
        } finally {
            lock.unlock();
        }
        if (completed) {
            for (final Consumer<T> listener : pending) {
                try {
                    listener.accept(result);
                } catch (Throwable ignored) {
                    IgnoredFailure.acknowledge();
                }
            }
        }
        return completed;
    }

    @Override
    public boolean isDone() {
        lock.lock();
        try {
            return done;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public T resultNow() {
        lock.lock();
        try {
            if (!done) {
                throw new IllegalStateException("result is not complete");
            }
            return Objects.requireNonNull(value);
        } finally {
            lock.unlock();
        }
    }

    private void register(final Consumer<T> listener) {
        final T current;
        lock.lock();
        try {
            if (!done) {
                listeners.add(listener);
                return;
            }
            current = Objects.requireNonNull(value);
        } finally {
            lock.unlock();
        }
        listener.accept(current);
    }

    private boolean removeListener(final Consumer<T> listener) {
        lock.lock();
        try {
            return listeners.remove(listener);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Observation observe(final Consumer<? super T> observer) {
        return observe(observer, defaultExecutor);
    }

    @Override
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public Observation observe(final Consumer<? super T> observer, final Executor executor) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(observer);
        final Observation observation = new Observation();
        final Runnable release = reserve();
        if (release == null) {
            observation.finish(new ResourceExhaustedException(Resource.OBSERVATIONS));
        } else {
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
        }
        return observation;
    }

    @FunctionalInterface
    public interface Listening {

        void cancel();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public Listening listen(final Consumer<? super T> listener) {
        Objects.requireNonNull(listener);
        final Runnable release = reserve();
        if (release == null) {
            throw new ResourceExhaustedException(Resource.OBSERVATIONS);
        }
        final Consumer<T> registered = result -> {
            try {
                listener.accept(result);
            } catch (Throwable ignored) {
                IgnoredFailure.acknowledge();
            } finally {
                release.run();
            }
        };
        register(registered);
        return () -> {
            final boolean removed = removeListener(registered);
            if (removed) {
                release.run();
            }
        };
    }

    @Override
    @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
    public CompletionStage<T> toCompletionStage(final Executor executor) {
        Objects.requireNonNull(executor);
        final CompletableFuture<T> future = new CompletableFuture<>();
        final Runnable release = reserve();
        if (release == null) {
            future.completeExceptionally(new ResourceExhaustedException(Resource.OBSERVATIONS));
        } else {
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
                final boolean removed = future.isCancelled() && removeListener(listener);
                if (removed) {
                    release.run();
                }
            });
        }
        return future;
    }
}
