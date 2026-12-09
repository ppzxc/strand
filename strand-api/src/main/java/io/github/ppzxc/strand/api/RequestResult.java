package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class RequestResult {
    private final int responseStatus;
    private final Certainty certaintyValue;
    private final byte[] responsePayload;
    private final @Nullable Resource exhaustedResource;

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

    public static RequestResult resourceExhausted(final Resource resource) {
        return new RequestResult(
                Status.RESOURCE_EXHAUSTED, Certainty.NOT_PROCESSED, new byte[0], Objects.requireNonNull(resource));
    }

    public Optional<Resource> resource() {
        return Optional.ofNullable(exhaustedResource);
    }

    public int status() {
        return responseStatus;
    }

    public Certainty certainty() {
        return certaintyValue;
    }

    public byte[] payload() {
        return responsePayload.clone();
    }
}
