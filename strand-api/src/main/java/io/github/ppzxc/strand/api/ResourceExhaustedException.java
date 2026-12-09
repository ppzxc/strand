package io.github.ppzxc.strand.api;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ResourceExhaustedException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final Resource exhaustedResource;

    public ResourceExhaustedException(final Resource resource) {
        super("resource exhausted: " + Objects.requireNonNull(resource));
        this.exhaustedResource = resource;
    }

    public Resource resource() {
        return exhaustedResource;
    }
}
