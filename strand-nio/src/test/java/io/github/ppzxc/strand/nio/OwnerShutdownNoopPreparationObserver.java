package io.github.ppzxc.strand.nio;

final class OwnerShutdownNoopPreparationObserver implements ConnectionParams.PreparationObserver {
    @Override
    public void ready(final NioStrandConnection connection) {}

    @Override
    public void failed(final PreparationFailure value) {}
}
