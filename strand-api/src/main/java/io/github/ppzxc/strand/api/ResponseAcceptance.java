package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Reports whether a response was accepted for transmission. */
@NullMarked
public final class ResponseAcceptance {
    private final AcceptanceKind acceptanceKind;
    private final @Nullable Resource exhaustedResource;

    private ResponseAcceptance(final AcceptanceKind kind, final @Nullable Resource resource) {
        this.acceptanceKind = kind;
        this.exhaustedResource = resource;
    }

    /** Creates a value for a response accepted for transmission. */
    public static ResponseAcceptance accepted() {
        return new ResponseAcceptance(AcceptanceKind.ACCEPTED, null);
    }

    /** Creates a value for a request that already has a response. */
    public static ResponseAcceptance alreadyResponded() {
        return new ResponseAcceptance(AcceptanceKind.ALREADY_RESPONDED, null);
    }

    /** Creates a value for a request that ended before the response. */
    public static ResponseAcceptance requestEnded() {
        return new ResponseAcceptance(AcceptanceKind.REQUEST_ENDED, null);
    }

    /** Creates a value for a response rejected by a resource limit. */
    public static ResponseAcceptance resourceExhausted(final Resource resource) {
        return new ResponseAcceptance(AcceptanceKind.RESOURCE_EXHAUSTED, Objects.requireNonNull(resource));
    }

    /** Returns the response acceptance outcome. */
    public AcceptanceKind kind() {
        return acceptanceKind;
    }

    /** Returns the exhausted resource when the response was rejected for capacity. */
    public Optional<Resource> resource() {
        return Optional.ofNullable(exhaustedResource);
    }
}
