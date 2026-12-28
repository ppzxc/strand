package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.HdrHistogram.Histogram;

final class LoadWindow {
    private final JsonObject encoded;
    private final Histogram latency;

    private LoadWindow(final JsonObject encoded) {
        this.encoded = encoded;
        this.latency = Histograms.decode(encoded.get(LoadBucket.LATENCY).getAsString());
    }

    static LoadWindow[] decode(final JsonArray encoded) {
        return encoded.asList().stream()
                .map(JsonElement::getAsJsonObject)
                .map(LoadWindow::new)
                .toArray(LoadWindow[]::new);
    }

    long requests() {
        return encoded.get(LoadBucket.REQUESTS).getAsLong();
    }

    long responses() {
        return encoded.get(LoadBucket.RESPONSES).getAsLong();
    }

    long failures() {
        return encoded.getAsJsonObject(LoadBucket.FAILURES).asMap().values().stream()
                .mapToLong(JsonElement::getAsLong)
                .sum();
    }

    long p99Micros() {
        return LoadLatencyMetrics.p99(latency);
    }

    boolean everyRequestSucceededWithin(final long p99Limit) {
        return requests() > 0 && latency.getTotalCount() == requests() && p99Micros() <= p99Limit;
    }

    JsonObject counts() {
        final JsonObject json = encoded.deepCopy();
        json.remove(LoadBucket.LATENCY);
        return json;
    }

    JsonObject summary() {
        final JsonObject json = counts();
        json.add("latencyMicros", Histograms.percentiles(latency));
        return json;
    }
}
