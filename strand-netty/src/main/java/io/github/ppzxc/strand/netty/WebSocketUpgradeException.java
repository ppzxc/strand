package io.github.ppzxc.strand.netty;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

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

    public int httpStatus() {
        return httpStatusCode;
    }
}
