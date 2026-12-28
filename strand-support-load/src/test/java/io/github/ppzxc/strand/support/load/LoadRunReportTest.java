package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class LoadRunReportTest {
    @Test
    void theRunMeasurementKeepsTheObservationFailureCount() throws Orchestrator.RunFailed {
        final JsonObject raw = new JsonObject();
        raw.addProperty("measureNanos", 1_000_000_000L);
        raw.addProperty("requests", 10);
        raw.addProperty("responses", 9);
        raw.addProperty("windowResponses", 9);
        raw.addProperty("inBodyBytes", 576);
        raw.addProperty("outBodyBytes", 576);
        raw.addProperty("errors", 1);
        raw.addProperty("unknown", 0);
        raw.addProperty("observationFailures", 3);

        final JsonObject run = LoadRunReport.runJson(raw, new JsonObject(), 1, 2);

        assertThat(run.getAsJsonObject("measurement").get("observationFailures").getAsLong())
                .isEqualTo(3);
    }
}
