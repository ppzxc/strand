package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

/// Signals a failed WebSocket transport upgrade.
@NullMarked
public final class WireUpgradeException extends IOException {
    private static final long serialVersionUID = 1L;

    private final int httpStatusCode;

    WireUpgradeException(final String message, final int httpStatus, final Throwable cause) {
        super(message, cause);
        this.httpStatusCode = httpStatus;
    }

    WireUpgradeException(final String message, final int httpStatus) {
        super(message);
        this.httpStatusCode = httpStatus;
    }

    public int httpStatus() {
        return httpStatusCode;
    }
}
