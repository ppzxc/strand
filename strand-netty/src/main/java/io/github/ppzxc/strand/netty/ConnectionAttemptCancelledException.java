package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Signals that a Netty connection attempt was cancelled.
@NullMarked
public final class ConnectionAttemptCancelledException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    ConnectionAttemptCancelledException() {
        super("연결 시도가 취소됐다");
    }
}
