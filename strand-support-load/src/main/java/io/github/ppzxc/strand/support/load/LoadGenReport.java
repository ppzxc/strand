package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

final class LoadGenReport {
    private LoadGenReport() {}

    static JsonObject json(
            final RunConfig config,
            final LoadMetrics metrics,
            final LoadLatencyMetrics latency,
            final LoadPacer.Measurement measurement,
            final LoadMarks marks,
            final @Nullable JsonObject negotiated) {
        final JsonObject result = new JsonObject();
        metrics.addCountsTo(result);
        final long completed = result.get("windowResponses").getAsLong();
        result.addProperty("inBodyBytes", completed * config.requestBytes);
        result.addProperty("outBodyBytes", completed * config.responseBytes);
        result.addProperty("measureNanos", measurement.measureNanos());
        result.addProperty("connectionsEnded", measurement.endedConnections());
        marks.addTo(result);
        if (negotiated != null) {
            result.add("tls", negotiated);
        }
        latency.addTo(result);
        result.addProperty("connections", config.connections);
        result.addProperty("latencyBasis", config.openLoop ? "scheduled" : "send");
        result.addProperty("loadgenBottleneck", config.openLoop && (measurement.gaveUp() || latency.fellBehind()));
        return result;
    }
}
