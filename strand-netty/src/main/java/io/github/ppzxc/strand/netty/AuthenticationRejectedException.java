package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Signals that peer credentials were rejected.
@NullMarked
public final class AuthenticationRejectedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    AuthenticationRejectedException() {
        super("자격 증명이 거부됐다");
    }
}
