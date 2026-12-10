package io.github.ppzxc.strand.test.conformance;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class InvalidVectorException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidVectorException(final String message) {
        super(message);
    }

    InvalidVectorException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
