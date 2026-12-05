package io.github.ppzxc.strand.api;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class FailingCallbacks {
    private FailingCallbacks() {}

    static <T> Consumer<T> unexpectedObserver(final String message) {
        return value -> {
            throw new AssertionError(message);
        };
    }

    static <T> Consumer<T> failingObserver(final RuntimeException failure) {
        return value -> {
            failWith(failure);
        };
    }

    static Executor unexpectedExecutor(final String message) {
        return task -> {
            throw new AssertionError(message);
        };
    }

    static Executor rejectingExecutor() {
        return task -> {
            throw new RejectedExecutionException();
        };
    }

    static Executor errorExecutor() {
        return task -> {
            throw new AssertionError();
        };
    }

    private static <T, E extends Throwable> T failWith(final E failure) throws E {
        throw failure;
    }
}
