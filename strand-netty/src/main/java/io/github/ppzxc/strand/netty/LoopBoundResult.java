package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.DefaultPromise;
import io.netty.util.concurrent.Future;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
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

    Future<RequestResult> toFuture() {
        final ConversionPromise promise = new ConversionPromise(loop);
        try {
            promise.listening = delegate.listen(promise::trySuccess);
        } catch (Throwable error) {
            promise.tryFailure(error);
        }
        return promise;
    }

    private static final class ConversionPromise extends DefaultPromise<RequestResult> {
        volatile ResultCompletion.Listening listening = () -> {};

        ConversionPromise(final EventLoop loop) {
            super(loop);
        }

        @Override
        public boolean cancel(final boolean mayInterruptIfRunning) {
            final boolean cancelled = super.cancel(mayInterruptIfRunning);
            if (cancelled) {
                listening.cancel();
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
    public Observation observe(final Executor executor, final Consumer<? super RequestResult> observer) {
        return delegate.observe(executor, observer);
    }

    @Override
    public CompletionStage<RequestResult> toCompletionStage(final Executor executor) {
        return delegate.toCompletionStage(executor);
    }
}
