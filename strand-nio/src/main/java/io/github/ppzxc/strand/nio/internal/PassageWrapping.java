package io.github.ppzxc.strand.nio.internal;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Defines wrappers applied to transport passages. */
@NullMarked
public final class PassageWrapping {

    /** Identifies the endpoint where a passage wrapper is applied. */
    public enum Side {
        CLIENT,
        SERVER
    }

    /** Wraps a transport passage for one connection endpoint. */
    @FunctionalInterface
    public interface Wrapper {

        Passage wrap(Side side, Passage passage);
    }

    private PassageWrapping() {}

    public static Passage wrap(final @Nullable Wrapper wrapper, final Side side, final Passage passage) {
        return wrapper == null || passage instanceof TlsPassage ? passage : wrapper.wrap(side, passage);
    }
}
