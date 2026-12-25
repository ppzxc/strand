package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;

public final class OutputFailedException extends IOException {
    private static final long serialVersionUID = 1L;

    public OutputFailedException(final IOException transportFailure) {
        super(transportFailure);
    }
}
