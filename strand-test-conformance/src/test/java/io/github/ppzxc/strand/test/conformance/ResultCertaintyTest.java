package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResultCertaintyTest {

    private static final String CERTAINTY_FIELD = "certainty";
    private static final String STATUS_FIELD = "status";
    private static final String STREAM_ID_FIELD = "stream_id";
    private static final String NOT_PROCESSED = "not_processed";
    private static final String UNKNOWN = "unknown";

    private static List<JsonObject> resultEvents(final JsonObject vector) {
        final List<JsonObject> results = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            for (final JsonElement event : step.getAsJsonObject().getAsJsonArray("events")) {
                if (Objects.equals(event.getAsJsonObject().get("event").getAsString(), "result")) {
                    results.add(event.getAsJsonObject());
                }
            }
        }
        return results;
    }

    @Test
    void everyResultEventInEveryVectorStatesItsCertainty() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                for (final JsonObject result : resultEvents(entry.getValue())) {
                    seen++;
                    softly.assertThat(result.has(CERTAINTY_FIELD))
                            .as(entry.getKey())
                            .isTrue();
                    softly.assertThat(result.get(CERTAINTY_FIELD).getAsString())
                            .as(entry.getKey())
                            .isIn("response", NOT_PROCESSED, UNKNOWN);
                }
            }
            softly.assertThat(seen).isGreaterThan(40);
        });
    }

    @Test
    void certaintyMatchesTheStatusItAccompanies() {
        assertSoftly(softly -> {
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                for (final JsonObject result : resultEvents(entry.getValue())) {
                    final String status = result.get(STATUS_FIELD).getAsString();
                    final String certainty = result.get(CERTAINTY_FIELD).getAsString();
                    softly.assertThat(!Objects.equals(status, "OK") || Objects.equals(certainty, "response"))
                            .as(entry.getKey() + ": OK certainty")
                            .isTrue();
                    softly.assertThat(result.has(STREAM_ID_FIELD) || Objects.equals(certainty, NOT_PROCESSED))
                            .as(entry.getKey() + ": absent stream certainty")
                            .isTrue();
                    softly.assertThat(result.has(STREAM_ID_FIELD)
                                    || Arrays.asList("UNAVAILABLE", "CANCELLED", "DEADLINE_EXCEEDED")
                                            .contains(status))
                            .as(entry.getKey() + ": absent stream status")
                            .isTrue();
                }
            }
        });
    }

    @Test
    void requestsFailingBeforeTheStreamOpensAssertANotProcessedResultWithoutStreamId() {
        assertSoftly(softly -> {
            for (final String key : Arrays.asList(
                    "close-races/request-after-close-sent-fails-locally",
                    "close-races/request-after-close-received-fails-locally-server",
                    "close-races/close-received-blocks-opening-new-stream",
                    "streams/exhaustion-after-last-number-sends-close-client",
                    "streams/exhaustion-after-last-number-sends-close-server",
                    "streams/exhaustion-after-close-received-sends-no-close",
                    "streams/exhaustion-after-close-sent-sends-no-second-close",
                    "streams/exhaustion-with-pending-stream-closes-after-it-ends",
                    "streams/exhaustion-takes-precedence-over-peer-limit",
                    "backpressure/local-failure-at-peer-limit-sends-nothing-and-keeps-the-number")) {
                final JsonObject vector = RawVectors.byKey().get(key);
                softly.assertThat(vector).as(key).isNotNull();
                softly.assertThat(resultEvents(vector))
                        .as(key)
                        .anyMatch(r -> !r.has(STREAM_ID_FIELD)
                                && Objects.equals(r.get(STATUS_FIELD).getAsString(), "UNAVAILABLE")
                                && Objects.equals(r.get(CERTAINTY_FIELD).getAsString(), NOT_PROCESSED));
            }
        });
    }

    private static List<JsonObject> resultsOf(final String key) {
        final JsonObject vector = RawVectors.byKey().get(key);
        assertThat(vector).as(key).isNotNull();
        final List<JsonObject> results = resultEvents(vector);
        assertThat(results).as(key).isNotEmpty();
        return results;
    }

    @Test
    void refusedResetAndConnectionEndAreDistinguished() {
        assertSoftly(softly -> {
            softly.assertThat(resultsOf("streams/sender-reset-received-refused"))
                    .allMatch(r -> Objects.equals(r.get(CERTAINTY_FIELD).getAsString(), NOT_PROCESSED));
            softly.assertThat(resultsOf("close-races/disconnect-fails-pending-request-with-unavailable"))
                    .allMatch(r -> Objects.equals(r.get(CERTAINTY_FIELD).getAsString(), UNKNOWN));
            softly.assertThat(resultsOf("streams/sender-own-cancel-sent"))
                    .allMatch(r -> Objects.equals(r.get(CERTAINTY_FIELD).getAsString(), UNKNOWN));
        });
    }

    @Test
    void deadlineVectorsAssertBothOutcomesOfSection441() {
        final JsonObject queued =
                RawVectors.byKey().get("streams/request-deadline-of-queued-request-ends-without-stream-id");
        final JsonObject written = RawVectors.byKey().get("streams/request-deadline-after-write-sends-reset-cancel");
        assertSoftly(softly -> {
            softly.assertThat(queued).isNotNull();
            softly.assertThat(resultEvents(queued)).singleElement().satisfies(r -> {
                softly.assertThat(r.has(STREAM_ID_FIELD)).isFalse();
                softly.assertThat(r.get(STATUS_FIELD).getAsString()).isEqualTo("DEADLINE_EXCEEDED");
                softly.assertThat(r.get(CERTAINTY_FIELD).getAsString()).isEqualTo(NOT_PROCESSED);
            });
            softly.assertThat(written).isNotNull();
            softly.assertThat(resultEvents(written)).singleElement().satisfies(r -> {
                softly.assertThat(r.get(STREAM_ID_FIELD).getAsString()).isEqualTo("1");
                softly.assertThat(r.get(STATUS_FIELD).getAsString()).isEqualTo("DEADLINE_EXCEEDED");
                softly.assertThat(r.get(CERTAINTY_FIELD).getAsString()).isEqualTo(UNKNOWN);
            });
        });
    }

    @Test
    void formatDocumentSection62ListsTheQueuedRequestOutcomes() throws IOException {
        final Path doc = RequirementIndex.repositoryRoot().resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
        final String text = new String(Files.readAllBytes(doc), StandardCharsets.UTF_8);
        final String section = text.substring(text.indexOf("### 6.2"), text.indexOf("## 7."));
        final String steps = text.substring(text.indexOf("## 5. 단계"), text.indexOf("## 6."));
        assertSoftly(softly -> {
            softly.assertThat(section)
                    .contains("`UNAVAILABLE`", "`CANCELLED`", "`DEADLINE_EXCEEDED`")
                    .doesNotContain("`status`가 `UNAVAILABLE`이고 `certainty`가 `not_processed`여야 한다");
            softly.assertThat(steps).contains("`deadline_ms`");
        });
    }
}
