package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ConnectionEndedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient CloseNotice closeNotice;

    ConnectionEndedException(final CloseNotice closeNotice) {
        super("준비 중 연결이 끝났다: " + closeNotice.kind());
        this.closeNotice = closeNotice;
    }

    public CloseNotice notice() {
        return closeNotice;
    }
}
