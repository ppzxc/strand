package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "The compiler-provided package-private constructor is sufficient; an explicit empty constructor conflicts with PMD empty-constructor rules.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadLatencyMetrics {
    static final long MAX_SEND_LAG_US = 5_000;

    private final Histogram latency = new ConcurrentHistogram(3_600_000_000L, 3);
    private final Histogram sendLag = new ConcurrentHistogram(3_600_000_000L, 3);

    static boolean inMeasurementWindow(final long completedAt, final long start, final long end) {
        return completedAt >= start && completedAt < end;
    }

    void warm() {
        for (long value = 1; value < 3_600_000_000L; value = value * 3 / 2 + 1) {
            latency.recordValue(value);
            sendLag.recordValue(value);
        }
        latency.reset();
        sendLag.reset();
    }

    void recordSendLag(final long intended) {
        sendLag.recordValue(Math.max(0, (System.nanoTime() - intended) / 1_000));
    }

    void record(final long completedAt, final long intended) {
        latency.recordValue(Math.max(0, (completedAt - intended) / 1_000));
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The JSON object is initialized where its response field is emitted.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void addTo(final JsonObject result) {
        final JsonObject latencyMicros = new JsonObject();
        latencyMicros.addProperty("p50", latency.getValueAtPercentile(50.0));
        latencyMicros.addProperty("p99", latency.getValueAtPercentile(99.0));
        latencyMicros.addProperty("p999", latency.getValueAtPercentile(99.9));
        latencyMicros.addProperty("max", latency.getMaxValue());
        latencyMicros.addProperty("mean", latency.getMean());
        result.add("latencyMicros", latencyMicros);
    }

    long sendLagP99() {
        return sendLag.getValueAtPercentile(99.0);
    }
}
