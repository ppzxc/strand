package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Reports that connection preparation exceeded its deadline. */
@NullMarked
public final class PreparationDeadlineExceededException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    PreparationDeadlineExceededException() {
        super("준비 기한이 지났다");
    }
}
