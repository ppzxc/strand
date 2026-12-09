package io.github.ppzxc.strand.api;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class ResponseAcceptance {
    private final AcceptanceKind acceptanceKind;
    private final @Nullable Resource exhaustedResource;

    private ResponseAcceptance(final AcceptanceKind kind, final @Nullable Resource resource) {
        this.acceptanceKind = kind;
        this.exhaustedResource = resource;
    }

    public static ResponseAcceptance accepted() {
        return new ResponseAcceptance(AcceptanceKind.ACCEPTED, null);
    }

    public static ResponseAcceptance alreadyResponded() {
        return new ResponseAcceptance(AcceptanceKind.ALREADY_RESPONDED, null);
    }

    public static ResponseAcceptance requestEnded() {
        return new ResponseAcceptance(AcceptanceKind.REQUEST_ENDED, null);
    }

    public static ResponseAcceptance resourceExhausted(final Resource resource) {
        return new ResponseAcceptance(AcceptanceKind.RESOURCE_EXHAUSTED, Objects.requireNonNull(resource));
    }

    public AcceptanceKind kind() {
        return acceptanceKind;
    }

    public Optional<Resource> resource() {
        return Optional.ofNullable(exhaustedResource);
    }
}
