package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Objects;

final class SoakReport {
    private SoakReport() {}

    @SuppressWarnings({"PMD.LawOfDemeter"})
    static JsonObject header(final RunConfig config) {
        final JsonObject soakConfig = new JsonObject();
        soakConfig.addProperty("transport", config.transport);
        soakConfig.addProperty("tls", config.tls);
        soakConfig.addProperty("connections", config.connections);
        config.addBodiesTo(soakConfig);
        soakConfig.addProperty("rateTargetPerSecond", config.ratePerSecond());
        soakConfig.addProperty("durationMillis", config.measure.toMillis());
        soakConfig.addProperty("sampleIntervalMillis", config.sampleInterval.toMillis());
        soakConfig.addProperty("leakDetection", config.leakDetection);

        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "soak");
        result.addProperty("status", "OK");
        result.add("metadata", LoadRunReport.stallMetadata(config));
        result.add("config", soakConfig);
        return result;
    }

    static JsonObject leaks(final RunConfig config, final StderrCapture serverErr) {
        final JsonObject leaks = new JsonObject();
        leaks.addProperty("count", serverErr.leakCount());
        final JsonArray lines = new JsonArray();
        serverErr.leakLines().forEach(lines::add);
        leaks.add("lines", lines);
        leaks.addProperty("detector", "netty ResourceLeakDetector(" + config.leakDetection + "), 서버 표준 오류의 LEAK: 줄");
        leaks.addProperty("lowerBound", true);
        leaks.addProperty("applicable", Objects.equals(config.transport, "netty"));
        return leaks;
    }
}
