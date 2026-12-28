package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

class LoadMetricsTest {
    @Test
    void aWarmupObservationFailureEndsTheRequestWithoutBeingCounted() {
        final LoadMetrics metrics = new LoadMetrics(new LoadLatencyMetrics(), new LoadTimeline(List.of()));
        metrics.requestSent(false, false, 0);
        metrics.requestSent(true, false, 0);

        metrics.observationFailed(false);
        metrics.observationFailed(true);

        final JsonObject counts = new JsonObject();
        metrics.addCountsTo(counts);
        assertThat(counts.get("observationFailures").getAsLong()).isEqualTo(1);
        assertThat(metrics.outstandingCount()).isZero();
    }
}
