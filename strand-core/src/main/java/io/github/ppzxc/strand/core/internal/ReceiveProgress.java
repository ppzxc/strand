package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Reports how much input an endpoint consumed and whether more collection is
 * needed. */
@NullMarked
public final class ReceiveProgress {
    private final int bytesConsumed;
    private final boolean needsCollection;

    ReceiveProgress(final int consumed, final boolean needsCollection) {
        this.bytesConsumed = consumed;
        this.needsCollection = needsCollection;
    }

    public int consumed() {
        return bytesConsumed;
    }

    public boolean collectionRequired() {
        return needsCollection;
    }
}
