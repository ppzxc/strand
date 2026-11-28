package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

/// Signals a failed WebSocket transport upgrade.
@NullMarked
public final class WireUpgradeException extends IOException {
    private static final long serialVersionUID = 1L;

    private final int httpStatus;

    WireUpgradeException(final String message, final int httpStatus, final Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
    }

    WireUpgradeException(final String message, final int httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
