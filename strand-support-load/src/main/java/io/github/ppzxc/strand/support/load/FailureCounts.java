package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicLong;

final class FailureCounts {
    private final AtomicLong localLimit = new AtomicLong();
    private final AtomicLong notProcessed = new AtomicLong();
    private final AtomicLong unknown = new AtomicLong();
    private final AtomicLong other;

    FailureCounts() {
        this.other = new AtomicLong();
    }

    private AtomicLong counter(final FailureKind kind) {
        return switch (kind) {
            case LOCAL_LIMIT -> localLimit;
            case NOT_PROCESSED -> notProcessed;
            case UNKNOWN -> unknown;
            case OTHER -> other;
        };
    }

    void record(final FailureKind kind) {
        counter(kind).incrementAndGet();
    }

    long count(final FailureKind kind) {
        return counter(kind).get();
    }

    long total() {
        long total = 0;
        for (final FailureKind kind : FailureKind.values()) {
            total += count(kind);
        }
        return total;
    }

    void absorb(final JsonObject json) {
        for (final FailureKind kind : FailureKind.values()) {
            counter(kind).addAndGet(json.get(kind.label()).getAsLong());
        }
    }

    JsonObject toJson() {
        final JsonObject json = new JsonObject();
        for (final FailureKind kind : FailureKind.values()) {
            json.addProperty(kind.label(), count(kind));
        }
        return json;
    }
}
