package io.github.ppzxc.strand.api;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Indicates that a request could not reserve the required resource. */
@NullMarked
public final class ResourceExhaustedException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final Resource exhaustedResource;

    /** Creates an exception for the resource whose reservation failed. */
    public ResourceExhaustedException(final Resource resource) {
        super("resource exhausted: " + Objects.requireNonNull(resource));
        this.exhaustedResource = resource;
    }

    /** Returns the resource whose reservation failed. */
    public Resource resource() {
        return exhaustedResource;
    }
}
