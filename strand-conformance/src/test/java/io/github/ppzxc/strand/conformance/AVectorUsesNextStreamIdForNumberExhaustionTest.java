package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AVectorUsesNextStreamIdForNumberExhaustionTest {

    @Test
    void aVectorUsesNextStreamIdForNumberExhaustion() {
        final JsonObject client = NewVectorCoverageTest.vector(
                        "streams/exhaustion-after-last-number-sends-close-client")
                .getAsJsonObject(NewVectorCoverageTest.SETUP_FIELD);
        final JsonObject server = NewVectorCoverageTest.vector(
                        "streams/exhaustion-after-last-number-sends-close-server")
                .getAsJsonObject(NewVectorCoverageTest.SETUP_FIELD);
        assertSoftly(softly -> {
            softly.assertThat(client.get("next_stream_id").getAsString()).isEqualTo("9223372036854775807");
            softly.assertThat(server.get("next_stream_id").getAsString()).isEqualTo("9223372036854775806");
        });
    }

    @Test
    void aVectorUsesPingStepWithAckTimeout() {
        final JsonObject vector = NewVectorCoverageTest.vector("ack-timeout/ping-ack-timeout-before-and-after-limit");
        final List<String> kinds = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray(NewVectorCoverageTest.STEPS_FIELD)) {
            kinds.add(step.getAsJsonObject().get("kind").getAsString());
        }
        assertSoftly(softly -> {
            softly.assertThat(vector.getAsJsonObject(NewVectorCoverageTest.SETUP_FIELD)
                            .getAsJsonObject(NewVectorCoverageTest.CONFIG_FIELD)
                            .has("ack_timeout_ms"))
                    .isTrue();
            softly.assertThat(kinds).contains("ping", "advance");
        });
    }

    @Test
    void timeVectorsNeverReachTheLimitExactly() {
        assertSoftly(softly -> {
            int declared = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                if (NewVectorCoverageTest.checkTimeoutVector(softly, entry.getKey(), entry.getValue())) {
                    declared++;
                }
            }
            softly.assertThat(declared).isGreaterThanOrEqualTo(11);
        });
    }

    @Test
    void requestCheckOrderIsRefusedThenUnimplementedThenInvalidArgument() {
        assertSoftly(softly -> {
            for (final String key : Arrays.asList(
                    "request-checks/limit-refusal-precedes-unknown-type",
                    "request-checks/limit-refusal-precedes-bad-extension-value")) {
                softly.assertThat(NewVectorCoverageTest.sentFrames(NewVectorCoverageTest.vector(key)))
                        .as(key)
                        .containsExactly("RESET/REFUSED");
            }
            for (final String key : Arrays.asList(
                    "request-checks/closing-drops-unknown-type-request",
                    "request-checks/closing-drops-bad-extension-value-request",
                    "request-checks/closing-drops-unknown-type-with-bad-extension-value")) {
                softly.assertThat(NewVectorCoverageTest.sentFrames(NewVectorCoverageTest.vector(key)))
                        .as(key)
                        .isEmpty();
            }
            softly.assertThat(NewVectorCoverageTest.sentFrames(
                            NewVectorCoverageTest.vector("request-checks/unknown-type-precedes-bad-extension-value")))
                    .containsExactly("258/UNIMPLEMENTED");
            softly.assertThat(NewVectorCoverageTest.sentFrames(
                            NewVectorCoverageTest.vector("request-checks/timeout-length-three-is-invalid-argument")))
                    .containsExactly("257/INVALID_ARGUMENT");
        });
    }

    @Test
    void applicationCloseAfterAnyCloseSendsNothing() {
        assertSoftly(softly -> {
            for (final String key : Arrays.asList(
                    "close-races/application-close-after-close-sent-sends-nothing",
                    "close-races/application-close-after-close-received-sends-nothing")) {
                final JsonArray steps =
                        NewVectorCoverageTest.vector(key).getAsJsonArray(NewVectorCoverageTest.STEPS_FIELD);
                final JsonObject last = steps.get(steps.size() - 1).getAsJsonObject();
                softly.assertThat(last.get("kind").getAsString()).isEqualTo("close");
                softly.assertThat(last.getAsJsonArray("send")).isEmpty();
            }
        });
    }
}
