package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class OwnerShutdownNoopPreparationObserver implements ConnectionParams.PreparationObserver {
    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void ready(final NioStrandConnection connection) {}

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    public void failed(final PreparationFailure value) {}
}
