package io.github.ppzxc.strand.api;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/** Optional deadline settings for an outgoing request. */
@NullMarked
public final class RequestOptions {
    private final Optional<Duration> requestDeadline;

    private RequestOptions(final Optional<Duration> deadline) {
        this.requestDeadline = deadline;
    }

    /** Creates options without a request deadline. */
    public static RequestOptions noDeadline() {
        return new RequestOptions(Optional.empty());
    }

    /** Creates options with a deadline measured from request submission. */
    public static RequestOptions deadlineAfter(final Duration duration) {
        Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("deadline must not be negative");
        }
        return new RequestOptions(Optional.of(duration));
    }

    /** Returns the configured request deadline, if present. */
    public Optional<Duration> deadline() {
        return requestDeadline;
    }
}
