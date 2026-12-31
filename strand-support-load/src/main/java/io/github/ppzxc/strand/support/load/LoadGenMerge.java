package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.List;
import org.HdrHistogram.Histogram;

final class LoadGenMerge {
    private static final String LATENCY = "latencyHistogram";
    private static final String SEND_LAG = "sendLagHistogram";
    private static final String FAILURES = "failures";
    private static final String RESOURCE_SAMPLES = "samples";
    private static final String RESOURCES = "resources";
    private static final List<String> COUNTS = List.of(
            "requests",
            "responses",
            "windowResponses",
            "inBodyBytes",
            "outBodyBytes",
            "errors",
            "unknown",
            "observationFailures",
            "repeatedResults",
            "outstanding",
            ConnectionEnds.COUNT);

    private LoadGenMerge() {}

    static JsonObject merge(final List<JsonObject> reports) {
        final JsonObject merged = reports.get(0).deepCopy();
        for (final String name : COUNTS) {
            merged.addProperty(
                    name,
                    reports.stream()
                            .mapToLong(report -> report.get(name).getAsLong())
                            .sum());
        }
        merged.addProperty(
                "measureNanos",
                reports.stream()
                        .mapToLong(report -> report.get("measureNanos").getAsLong())
                        .max()
                        .orElse(0));
        final FailureCounts failures = new FailureCounts();
        reports.forEach(report -> failures.absorb(report.getAsJsonObject(FAILURES)));
        merged.add(FAILURES, failures.toJson());
        merged.add(ConnectionEnds.REASONS, ConnectionEnds.merge(reports));
        merged.add("latencyMicros", Histograms.percentiles(histogram(reports, LATENCY)));
        final Histogram sendLag = histogram(reports, SEND_LAG);
        merged.addProperty("sendLagP99Micros", LoadLatencyMetrics.p99(sendLag));
        merged.addProperty(
                "loadgenBottleneck",
                reports.stream()
                        .anyMatch(report -> report.get("loadgenBottleneck").getAsBoolean()));
        merged.add(RESOURCES, totalResources(reports));
        merged.add(LoadTimeline.PHASES, buckets(reports, LoadTimeline.PHASES));
        merged.add(LoadTimeline.WINDOWS, buckets(reports, LoadTimeline.WINDOWS));
        merged.remove(LATENCY);
        merged.remove(SEND_LAG);
        return merged;
    }

    static JsonArray separately(final List<JsonObject> reports, final List<JsonObject> machines) {
        final JsonArray loadgens = new JsonArray();
        for (int i = 0; i < reports.size(); i++) {
            final JsonObject loadgen = merge(List.of(reports.get(i)));
            if (loadgen.has(RESOURCE_SAMPLES)) {
                loadgen.add("trend", LoadRunReport.trendJson(samples(loadgen)));
            }
            for (final String name : List.of(LoadTimeline.PHASES, LoadTimeline.WINDOWS, RESOURCE_SAMPLES, "tls")) {
                loadgen.remove(name);
            }
            loadgen.addProperty("pid", Machine.pidIn(machines.get(i)));
            loadgens.add(loadgen);
        }
        return loadgens;
    }

    static List<JsonObject> samples(final JsonObject report) {
        return report.has(RESOURCE_SAMPLES)
                ? report.getAsJsonArray(RESOURCE_SAMPLES).asList().stream()
                        .map(JsonElement::getAsJsonObject)
                        .toList()
                : List.of();
    }

    private static Histogram histogram(final List<JsonObject> reports, final String name) {
        final Histogram histogram = new Histogram(3);
        reports.forEach(
                report -> histogram.add(Histograms.decode(report.get(name).getAsString())));
        return histogram;
    }

    private static JsonObject totalResources(final List<JsonObject> reports) {
        final JsonObject total = new JsonObject();
        for (final String name : reports.get(0).getAsJsonObject(RESOURCES).keySet()) {
            total.addProperty(
                    name,
                    reports.stream()
                            .map(report -> report.getAsJsonObject(RESOURCES).getAsJsonPrimitive(name))
                            .map(JsonPrimitive::getAsBigDecimal)
                            .reduce(BigDecimal::add)
                            .orElseThrow());
        }
        return total;
    }

    private static JsonArray buckets(final List<JsonObject> reports, final String name) {
        final JsonArray merged = new JsonArray();
        final int size = reports.get(0).getAsJsonArray(name).size();
        for (int i = 0; i < size; i++) {
            merged.add(bucket(reports, name, i));
        }
        return merged;
    }

    private static JsonObject bucket(final List<JsonObject> reports, final String name, final int index) {
        final LoadBucket bucket = new LoadBucket();
        reports.forEach(
                report -> bucket.absorb(report.getAsJsonArray(name).get(index).getAsJsonObject()));
        return bucket.encoded();
    }
}
