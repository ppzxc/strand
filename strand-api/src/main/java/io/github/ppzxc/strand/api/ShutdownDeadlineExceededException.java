package io.github.ppzxc.strand.api;

import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Reports that shutdown exceeded its deadline and includes remaining resources. */
@NullMarked
public final class ShutdownDeadlineExceededException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final ShutdownResult result;

    /** Creates an exception with the shutdown outcome that exceeded its deadline. */
    public ShutdownDeadlineExceededException(final ShutdownResult result) {
        super("shutdown deadline exceeded");
        this.result = Objects.requireNonNull(result);
        if (result.kind() != ShutdownKind.DEADLINE_EXCEEDED) {
            throw new IllegalArgumentException("result must be a deadline failure");
        }
    }

    /** Returns the resources that remained reserved when the deadline expired. */
    public Map<Resource, Long> remainingResources() {
        return result.remainingResources();
    }
}
