package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;

@SuppressWarnings("PMD.AtLeastOneConstructor")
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
        latency.recordValue(latencyMicros(completedAt, intended));
    }

    static long latencyMicros(final long completedAt, final long intended) {
        return Math.max(0, (completedAt - intended) / 1_000);
    }

    void addTo(final JsonObject result) {
        result.addProperty("latencyHistogram", Histograms.encode(latency));
        result.addProperty("sendLagHistogram", Histograms.encode(sendLag));
    }

    boolean fellBehind() {
        return p99(sendLag) > MAX_SEND_LAG_US;
    }

    static long p99(final Histogram histogram) {
        return histogram.getValueAtPercentile(99.0);
    }
}
