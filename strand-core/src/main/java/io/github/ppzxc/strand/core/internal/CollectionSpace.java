package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Available slots for queued events and protocol outputs. */
@NullMarked
public final class CollectionSpace {
    private final int eventSlots;
    private final int outputSlots;

    private CollectionSpace(final int events, final int outputs) {
        this.eventSlots = events;
        this.outputSlots = outputs;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static CollectionSpace of(final int events, final int outputs) {
        if (events < 1 || outputs < 1) {
            throw new IllegalArgumentException("수거 공간은 양수여야 한다");
        }
        return new CollectionSpace(events, outputs);
    }

    int events() {
        return eventSlots;
    }

    int outputs() {
        return outputSlots;
    }
}
