package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Result status, processing certainty, and response payload for a request. */
@NullMarked
public final class RequestResult {
    private final int responseStatus;
    private final Certainty certaintyValue;
    private final byte[] responsePayload;
    private final @Nullable Resource exhaustedResource;

    /// Creates a response result with a defensive copy of its payload.
    public RequestResult(final int status, final Certainty certainty, final byte[] payload) {
        this(status, certainty, payload, null);
    }

    private RequestResult(
            final int status, final Certainty certainty, final byte[] payload, final @Nullable Resource resource) {
        if (status < 0 || status > 255) {
            throw new IllegalArgumentException("invalid status");
        }
        this.responseStatus = status;
        this.exhaustedResource = resource;
        this.certaintyValue = Objects.requireNonNull(certainty);
        this.responsePayload = Objects.requireNonNull(payload).clone();
    }

    /// Creates a not-processed result for a resource limit rejection.
    public static RequestResult resourceExhausted(final Resource resource) {
        return new RequestResult(
                Status.RESOURCE_EXHAUSTED, Certainty.NOT_PROCESSED, new byte[0], Objects.requireNonNull(resource));
    }

    /// Returns the exhausted resource when the request was rejected for capacity.
    public Optional<Resource> resource() {
        return Optional.ofNullable(exhaustedResource);
    }

    /// Returns the response status code.
    public int status() {
        return responseStatus;
    }

    /// Returns the certainty of whether the request was processed.
    public Certainty certainty() {
        return certaintyValue;
    }

    /// Returns a defensive copy of the response payload.
    public byte[] payload() {
        return responsePayload.clone();
    }
}
