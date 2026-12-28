package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

final class LoadTimeline {
    static final String PHASES = "phases";
    static final String WINDOWS = "windows";
    private static final long SECOND_NANOS = 1_000_000_000L;

    private final AtomicLong start = new AtomicLong();
    private final long[] phaseEnds;
    private final long length;
    private final List<LoadBucket> phases;
    private final List<LoadBucket> windows;

    LoadTimeline(final List<LoadPhase> schedule) {
        this.phaseEnds = new long[schedule.size()];
        long end = 0;
        for (int i = 0; i < phaseEnds.length; i++) {
            end += schedule.get(i).nanos();
            phaseEnds[i] = end;
        }
        this.length = end;
        this.phases = buckets(phaseEnds.length);
        this.windows = buckets(Math.ceilDiv(end, SECOND_NANOS));
    }

    private static List<LoadBucket> buckets(final long count) {
        return Stream.generate(LoadBucket::new).limit(count).toList();
    }

    void begin(final long nanos) {
        start.set(nanos);
    }

    void requestSent(final long intended) {
        bucketsAt(intended).forEach(LoadBucket::requestSent);
    }

    void requestSucceeded(final long intended, final long completedAt) {
        final long micros = LoadLatencyMetrics.latencyMicros(completedAt, intended);
        bucketsAt(intended).forEach(bucket -> bucket.requestSucceeded(micros));
        bucketsAt(completedAt).forEach(LoadBucket::responseCompleted);
    }

    void requestFailed(final long intended, final FailureKind kind) {
        bucketsAt(intended).forEach(bucket -> bucket.requestFailed(kind));
    }

    private List<LoadBucket> bucketsAt(final long nanos) {
        if (nanos < start.get() || nanos - start.get() >= length) {
            return List.of();
        }
        final long offset = nanos - start.get();
        int phase = 0;
        while (offset >= phaseEnds[phase]) {
            phase++;
        }
        return List.of(phases.get(phase), windows.get((int) (offset / SECOND_NANOS)));
    }

    void addTo(final JsonObject json) {
        json.add(PHASES, encoded(phases));
        json.add(WINDOWS, encoded(windows));
    }

    private static JsonArray encoded(final List<LoadBucket> buckets) {
        final JsonArray array = new JsonArray();
        buckets.forEach(bucket -> array.add(bucket.encoded()));
        return array;
    }
}
