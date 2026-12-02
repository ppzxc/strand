package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class OwnerShutdownNoopPreparationObserver implements ConnectionParams.PreparationObserver {
    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason =
                    "This test observer intentionally ignores ready; comments on package-private test code are forbidden.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void ready(final NioStrandConnection connection) {}

    @Override
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason =
                    "This test observer intentionally ignores failure; comments on package-private test code are forbidden.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void failed(final PreparationFailure value) {}
}
