package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Reports a failure while preparing a connection. */
@NullMarked
public final class PreparationFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient PreparationFailure failureValue;

    PreparationFailedException(final PreparationFailure failure) {
        super("연결 준비 실패: " + failure.stage(), failure.cause());
        this.failureValue = failure;
    }

    /** Returns the failure details for the preparation attempt. */
    public PreparationFailure failure() {
        return failureValue;
    }
}
