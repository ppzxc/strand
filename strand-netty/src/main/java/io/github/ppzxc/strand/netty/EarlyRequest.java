package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Event;

final class EarlyRequest {
    private static final long OVERHEAD = 64;

    private final Event receivedEvent;
    private final long receivedAt;
    private final long retainedBytes;

    EarlyRequest(final Event event, final long receivedAtNanos) {
        this.receivedEvent = event;
        this.receivedAt = receivedAtNanos;
        this.retainedBytes = (long) event.body().length + event.extensions().length + OVERHEAD;
    }

    Event event() {
        return receivedEvent;
    }

    long streamId() {
        return receivedEvent.streamId();
    }

    long receivedAtNanos() {
        return receivedAt;
    }

    long preparationBytes() {
        return retainedBytes;
    }
}
