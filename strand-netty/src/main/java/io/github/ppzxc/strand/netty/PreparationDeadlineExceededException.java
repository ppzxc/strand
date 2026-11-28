package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Signals that connection setup exceeded its preparation deadline.
@NullMarked
public final class PreparationDeadlineExceededException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    PreparationDeadlineExceededException() {
        super("준비 기한이 지났다");
    }
}
