package io.github.ppzxc.strand.netty;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

/// Signals that the requested WebSocket upgrade failed.
@NullMarked
public final class WebSocketUpgradeException extends IOException {
    private static final long serialVersionUID = 1L;

    private final int httpStatusCode;

    WebSocketUpgradeException(final String message, final int httpStatus, final Throwable cause) {
        super(message, cause);
        this.httpStatusCode = httpStatus;
    }

    WebSocketUpgradeException(final String message, final int httpStatus) {
        super(message);
        this.httpStatusCode = httpStatus;
    }

    /// Returns the HTTP status associated with the failed upgrade.
    public int httpStatus() {
        return httpStatusCode;
    }
}
