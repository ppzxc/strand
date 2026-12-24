package io.github.ppzxc.strand.netty;

import java.util.concurrent.CompletableFuture;

final class ReadyFutureObserver implements ConnectionParams.PreparationObserver {
    private final CompletableFuture<NettyStrandConnection> outcome;

    ReadyFutureObserver(final CompletableFuture<NettyStrandConnection> ready) {
        this.outcome = ready;
    }

    @Override
    public void ready(final NettyStrandConnection value) {
        outcome.complete(value);
    }

    @Override
    public void failed(final PreparationFailure failure) {
        outcome.completeExceptionally(failure.cause());
    }
}
