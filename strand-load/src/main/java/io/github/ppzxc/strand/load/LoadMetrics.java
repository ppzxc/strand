package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LoadMetrics {
    private final LoadLatencyMetrics latency;
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong responded = new AtomicLong();
    private final AtomicLong respondedInWindow = new AtomicLong();
    private final AtomicLong windowStart = new AtomicLong();
    private final AtomicLong windowEnd = new AtomicLong(Long.MAX_VALUE);
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong unknown = new AtomicLong();
    private final AtomicLong observerFailures = new AtomicLong();
    private final AtomicLong outstanding = new AtomicLong();

    LoadMetrics(final LoadLatencyMetrics latency) {
        this.latency = latency;
    }

    void setWindow(final long start, final long end) {
        windowStart.set(start);
        windowEnd.set(end);
    }

    void requestSent(final boolean measured, final boolean openLoop, final long intended) {
        outstanding.incrementAndGet();
        if (measured) {
            sent.incrementAndGet();
            if (openLoop) {
                latency.recordSendLag(intended);
            }
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The success predicate must be initialized before updating mutually exclusive response counters.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    boolean measurementResponse(
            final RequestResult result, final int expectedLength, final long completedAt, final long intended) {
        final boolean successful = result.certainty() == Certainty.RESPONSE
                && result.status() == Status.OK
                && result.payload().length == expectedLength;
        if (result.certainty() == Certainty.UNKNOWN) {
            unknown.incrementAndGet();
        } else if (successful) {
            responded.incrementAndGet();
        } else {
            errors.incrementAndGet();
        }
        if (successful) {
            if (LoadLatencyMetrics.inMeasurementWindow(completedAt, windowStart.get(), windowEnd.get())) {
                respondedInWindow.incrementAndGet();
            }
            latency.record(completedAt, intended);
        }
        return successful;
    }

    boolean failedResponse(final RequestResult result) {
        return result.certainty() != Certainty.RESPONSE || result.status() != Status.OK;
    }

    void responseFinished() {
        outstanding.decrementAndGet();
    }

    void observationFailed() {
        observerFailures.incrementAndGet();
        outstanding.decrementAndGet();
    }

    long outstandingCount() {
        return outstanding.get();
    }

    void addCountsTo(final JsonObject result) {
        result.addProperty("requests", sent.get());
        result.addProperty("responses", responded.get());
        result.addProperty("windowResponses", respondedInWindow.get());
        result.addProperty("errors", errors.get());
        result.addProperty("unknown", unknown.get());
        result.addProperty("observationFailures", observerFailures.get());
    }
}
