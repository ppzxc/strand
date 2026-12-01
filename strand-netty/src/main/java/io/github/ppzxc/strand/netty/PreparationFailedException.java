package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Signals that a Netty connection attempt failed during preparation.
@NullMarked
public final class PreparationFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient PreparationFailure failureDetails;

    PreparationFailedException(final PreparationFailure failure) {
        super("연결 준비 실패: " + failure.stage(), failure.cause());
        this.failureDetails = failure;
    }

    /// Returns the details of the preparation failure.
    public PreparationFailure failure() {
        return failureDetails;
    }
}
