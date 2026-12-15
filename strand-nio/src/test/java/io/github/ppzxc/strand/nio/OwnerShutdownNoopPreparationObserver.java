package io.github.ppzxc.strand.nio;

final class OwnerShutdownNoopPreparationObserver implements ConnectionParams.PreparationObserver {
    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void ready(final NioStrandConnection connection) {}

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void failed(final PreparationFailure value) {}
}
