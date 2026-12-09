package io.github.ppzxc.strand.api;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
public interface Result<T> {
    boolean isDone();

    T resultNow();

    Observation observe(Consumer<? super T> observer);

    Observation observe(Consumer<? super T> observer, Executor executor);

    CompletionStage<T> toCompletionStage(Executor executor);
}
