package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.atomic.AtomicLong;

final class LoadMetrics {
    private final LoadLatencyMetrics latency;
    private final LoadTimeline timeline;
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong responded = new AtomicLong();
    private final AtomicLong respondedInWindow = new AtomicLong();
    private final AtomicLong windowStart = new AtomicLong();
    private final AtomicLong windowEnd = new AtomicLong(Long.MAX_VALUE);
    private final FailureCounts failures = new FailureCounts();
    private final AtomicLong observerFailures = new AtomicLong();
    private final AtomicLong repeated = new AtomicLong();
    private final AtomicLong outstanding = new AtomicLong();

    LoadMetrics(final LoadLatencyMetrics latency, final LoadTimeline timeline) {
        this.latency = latency;
        this.timeline = timeline;
    }

    void setWindow(final long start, final long end) {
        windowStart.set(start);
        windowEnd.set(end);
    }

    void requestSent(final boolean measured, final boolean openLoop, final long intended) {
        outstanding.incrementAndGet();
        if (measured) {
            sent.incrementAndGet();
            timeline.requestSent(intended);
            if (openLoop) {
                latency.recordSendLag(intended);
            }
        }
    }

    void measurementResponse(
            final RequestResult result, final int expectedLength, final long completedAt, final long intended) {
        final boolean successful = result.certainty() == Certainty.RESPONSE
                && result.status() == Status.OK
                && result.payload().length == expectedLength;
        if (successful) {
            responded.incrementAndGet();
            if (LoadLatencyMetrics.inMeasurementWindow(completedAt, windowStart.get(), windowEnd.get())) {
                respondedInWindow.incrementAndGet();
            }
            latency.record(completedAt, intended);
            timeline.requestSucceeded(intended, completedAt);
        } else {
            final FailureKind kind = FailureKind.classify(result);
            failures.record(kind);
            timeline.requestFailed(intended, kind);
        }
    }

    boolean failedResponse(final RequestResult result) {
        return result.certainty() != Certainty.RESPONSE || result.status() != Status.OK;
    }

    void responseFinished() {
        outstanding.decrementAndGet();
    }

    void observationFailed(final boolean measured) {
        if (measured) {
            observerFailures.incrementAndGet();
        }
        outstanding.decrementAndGet();
    }

    void resultRepeated() {
        repeated.incrementAndGet();
    }

    long outstandingCount() {
        return outstanding.get();
    }

    void addCountsTo(final JsonObject result) {
        result.addProperty("requests", sent.get());
        result.addProperty("responses", responded.get());
        result.addProperty("windowResponses", respondedInWindow.get());
        final long unknown = failures.count(FailureKind.UNKNOWN);
        result.addProperty("errors", failures.total() - unknown);
        result.addProperty("unknown", unknown);
        result.add("failures", failures.toJson());
        result.addProperty("observationFailures", observerFailures.get());
        result.addProperty("repeatedResults", repeated.get());
        result.addProperty("outstanding", outstanding.get());
        timeline.addTo(result);
    }
}
