package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicLong;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;

final class LoadBucket {
    private static final String REQUESTS = "requests";
    private static final String COMPLETED = "responses";
    private static final String FAILURES = "failures";
    private static final String LATENCY = "latencyHistogram";
    private static final double P99 = 99.0;

    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final FailureCounts failures = new FailureCounts();
    private final Histogram latency;

    LoadBucket() {
        this.latency = new ConcurrentHistogram(3);
    }

    void requestSent() {
        sent.incrementAndGet();
    }

    void responseCompleted() {
        completed.incrementAndGet();
    }

    void requestSucceeded(final long latencyMicros) {
        latency.recordValue(latencyMicros);
    }

    void requestFailed(final FailureKind kind) {
        failures.record(kind);
    }

    long p99Micros() {
        return latency.getValueAtPercentile(P99);
    }

    boolean everyRequestSucceededWithin(final long p99Limit) {
        final long requests = sent.get();
        return requests > 0 && latency.getTotalCount() == requests && p99Micros() <= p99Limit;
    }

    JsonObject encoded() {
        final JsonObject json = counts();
        json.addProperty(LATENCY, Histograms.encode(latency));
        return json;
    }

    void absorb(final JsonObject encoded) {
        sent.addAndGet(encoded.get(REQUESTS).getAsLong());
        completed.addAndGet(encoded.get(COMPLETED).getAsLong());
        failures.absorb(encoded.getAsJsonObject(FAILURES));
        latency.add(Histograms.decode(encoded.get(LATENCY).getAsString()));
    }

    JsonObject summary() {
        final JsonObject json = counts();
        json.add("latencyMicros", Histograms.percentiles(latency));
        return json;
    }

    private JsonObject counts() {
        final JsonObject json = new JsonObject();
        json.addProperty(REQUESTS, sent.get());
        json.addProperty(COMPLETED, completed.get());
        json.add(FAILURES, failures.toJson());
        return json;
    }
}
