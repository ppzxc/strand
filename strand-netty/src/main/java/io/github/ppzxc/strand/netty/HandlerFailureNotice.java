package io.github.ppzxc.strand.netty;

import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;

final class HandlerFailureNotice {
    private final @Nullable BiConsumer<IncomingRequest, Throwable> listener;

    HandlerFailureNotice(final @Nullable BiConsumer<IncomingRequest, Throwable> listener) {
        this.listener = listener;
    }

    void deliver(final IncomingRequest request, final Throwable failure) {
        if (listener != null) {
            listener.accept(request, failure);
        }
    }
}
