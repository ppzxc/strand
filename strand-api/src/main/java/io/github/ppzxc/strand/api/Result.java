package io.github.ppzxc.strand.api;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

/** Exposes a completed request result through observations or a completion stage. */
@NullMarked
public interface Result<T> {
    /** Returns whether the result is complete. */
    boolean isDone();

    /** Returns the completed value or throws while the result is pending. */
    T resultNow();

    /** Registers an observer on the result's default executor. */
    Observation observe(Consumer<? super T> observer);

    /** Registers an observer on the supplied executor. */
    Observation observe(Consumer<? super T> observer, Executor executor);

    /** Returns a completion stage whose listener runs on the supplied executor. */
    CompletionStage<T> toCompletionStage(Executor executor);
}
