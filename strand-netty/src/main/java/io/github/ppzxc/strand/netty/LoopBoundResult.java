package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.Future;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LoopBoundResult implements Result<RequestResult> {
    private final ResultCompletion<RequestResult> delegate;
    private final EventLoop loop;

    LoopBoundResult(final ResultCompletion<RequestResult> delegate, final EventLoop loop) {
        this.delegate = delegate;
        this.loop = loop;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Any failure while attaching the loop promise must fail that promise instead of escaping the event loop.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    Future<RequestResult> toFuture() {
        final ConversionPromise promise = new ConversionPromise(loop);
        try {
            promise.listenTo(delegate.listen(promise::trySuccess));
        } catch (Throwable error) {
            promise.tryFailure(error);
        }
        return promise;
    }

    private static final class ConversionPromise extends DefaultPromise<RequestResult> {
        private final AtomicReference<ResultCompletion.Listening> listening = new AtomicReference<>(() -> {});

        ConversionPromise(final EventLoop loop) {
            super(loop);
        }

        void listenTo(final ResultCompletion.Listening listener) {
            listening.set(listener);
        }

        @Override
        public boolean cancel(final boolean interrupt) {
            final boolean cancelled = super.cancel(interrupt);
            if (cancelled) {
                Objects.requireNonNull(listening.get()).cancel();
            }
            return cancelled;
        }
    }

    @Override
    public boolean isDone() {
        return delegate.isDone();
    }

    @Override
    public RequestResult resultNow() {
        return delegate.resultNow();
    }

    @Override
    public Observation observe(final Consumer<? super RequestResult> observer) {
        return delegate.observe(observer);
    }

    @Override
    public Observation observe(final Consumer<? super RequestResult> observer, final Executor executor) {
        return delegate.observe(observer, executor);
    }

    @Override
    public CompletionStage<RequestResult> toCompletionStage(final Executor executor) {
        return delegate.toCompletionStage(executor);
    }
}
