package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class RequestResult {
    private final int status;
    private final Certainty certainty;
    private final byte[] payload;
    private final @Nullable Resource resource;

    /// Creates a response result with a defensive copy of its payload.
    public RequestResult(final int status, final Certainty certainty, final byte[] payload) {
        this(status, certainty, payload, null);
    }

    private RequestResult(
            final int status, final Certainty certainty, final byte[] payload, final @Nullable Resource resource) {
        if (status < 0 || status > 255) throw new IllegalArgumentException("invalid status");
        this.status = status;
        this.resource = resource;
        this.certainty = Objects.requireNonNull(certainty);
        this.payload = Objects.requireNonNull(payload).clone();
    }

    /// Creates a not-processed result for a resource limit rejection.
    public static RequestResult resourceExhausted(final Resource resource) {
        return new RequestResult(
                Status.RESOURCE_EXHAUSTED, Certainty.NOT_PROCESSED, new byte[0], Objects.requireNonNull(resource));
    }

    /// Returns the exhausted resource when the request was rejected for capacity.
    public Optional<Resource> resource() {
        return Optional.ofNullable(resource);
    }

    /// Returns the response status code.
    public int status() {
        return status;
    }

    /// Returns the certainty of whether the request was processed.
    public Certainty certainty() {
        return certainty;
    }

    /// Returns a defensive copy of the response payload.
    public byte[] payload() {
        return payload.clone();
    }
}
