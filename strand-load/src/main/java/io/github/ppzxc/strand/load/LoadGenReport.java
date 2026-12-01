package io.github.ppzxc.strand.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.PrintStream;
import java.util.Queue;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LoadGenReport {
    private LoadGenReport() {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The JSON report is initialized after measurement and emitted at its use site.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void write(
            final RunConfig config,
            final LoadMetrics metrics,
            final LoadLatencyMetrics latency,
            final LoadPacer.Measurement measurement,
            final JsonObject resources,
            final @Nullable JsonObject negotiated,
            final Queue<JsonObject> soakSamples,
            final PrintStream out) {
        final JsonObject result = new JsonObject();
        metrics.addCountsTo(result);
        result.addProperty("measureNanos", measurement.measureNanos());
        result.add("resources", resources);
        if (config.soak) {
            final JsonArray samples = new JsonArray();
            soakSamples.forEach(samples::add);
            result.add("samples", samples);
        }
        if (negotiated != null) {
            result.add("tls", negotiated);
        }
        latency.addTo(result);

        result.addProperty("latencyBasis", config.openLoop ? "scheduled" : "send");
        final long lagP99 = latency.sendLagP99();
        result.addProperty("sendLagP99Micros", lagP99);
        result.addProperty(
                "loadgenBottleneck",
                config.openLoop && (measurement.gaveUp() || lagP99 > LoadLatencyMetrics.MAX_SEND_LAG_US));
        out.println(result);
        out.flush();
    }
}
