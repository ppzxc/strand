package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;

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

        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "soak");
        result.addProperty("status", "OK");
        result.add("metadata", LoadRunReport.stallMetadata(config));
        result.add("config", soakConfig);
        return result;
    }
}
