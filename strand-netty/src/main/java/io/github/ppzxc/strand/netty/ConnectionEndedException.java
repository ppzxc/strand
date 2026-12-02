package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import org.jspecify.annotations.NullMarked;

/// Signals that a connection has ended.
@NullMarked
public final class ConnectionEndedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient CloseNotice closeNotice;

    ConnectionEndedException(final CloseNotice notice) {
        super("준비 중 연결이 끝났다: " + notice.kind());
        this.closeNotice = notice;
    }

    /// Returns the close notice for the ended connection.
    public CloseNotice notice() {
        return closeNotice;
    }
}
