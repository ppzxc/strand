package io.github.ppzxc.strand.api;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class RequestOptions {
    private final Optional<Duration> requestDeadline;

    private RequestOptions(final Optional<Duration> deadline) {
        this.requestDeadline = deadline;
    }

    public static RequestOptions noDeadline() {
        return new RequestOptions(Optional.empty());
    }

    public static RequestOptions deadlineAfter(final Duration duration) {
        Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("deadline must not be negative");
        }
        return new RequestOptions(Optional.of(duration));
    }

    public Optional<Duration> deadline() {
        return requestDeadline;
    }
}
