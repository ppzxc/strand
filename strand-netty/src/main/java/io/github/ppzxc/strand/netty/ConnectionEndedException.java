package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ConnectionEndedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient CloseNotice closeNotice;

    ConnectionEndedException(final CloseNotice notice) {
        super("준비 중 연결이 끝났다: " + notice.kind());
        this.closeNotice = notice;
    }

    public CloseNotice notice() {
        return closeNotice;
    }
}
