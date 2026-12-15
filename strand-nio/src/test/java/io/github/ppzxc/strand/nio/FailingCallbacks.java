package io.github.ppzxc.strand.nio;

public final class FailingCallbacks {
    private FailingCallbacks() {}

    @SuppressWarnings("TypeParameterUnusedInFormals")
    public static <T, E extends Throwable> T failWith(final E failure) throws E {
        throw failure;
    }
}
