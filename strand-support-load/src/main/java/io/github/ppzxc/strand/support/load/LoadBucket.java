package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicLong;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;

final class LoadBucket {
    static final String REQUESTS = "requests";
    static final String RESPONSES = "responses";
    static final String FAILURES = "failures";
    static final String LATENCY = "latencyHistogram";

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

    JsonObject encoded() {
        final JsonObject json = new JsonObject();
        json.addProperty(REQUESTS, sent.get());
        json.addProperty(RESPONSES, completed.get());
        json.add(FAILURES, failures.toJson());
        json.addProperty(LATENCY, Histograms.encode(latency));
        return json;
    }

    void absorb(final JsonObject encoded) {
        sent.addAndGet(encoded.get(REQUESTS).getAsLong());
        completed.addAndGet(encoded.get(RESPONSES).getAsLong());
        failures.absorb(encoded.getAsJsonObject(FAILURES));
        latency.add(Histograms.decode(encoded.get(LATENCY).getAsString()));
    }
}
