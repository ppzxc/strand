package io.github.ppzxc.strand.netty;

public final class FailingCallbacks {
    private FailingCallbacks() {}

    public static <T, E extends Throwable> T failWith(final E failure) throws E {
        throw failure;
    }
}
