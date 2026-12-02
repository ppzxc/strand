package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CloseOnlyCodesTest {

    @Test
    void everyCloseSentWhenTheClockAdvancesIsUnresponsiveOrTheAuthWaitTimeout() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                seen += checkAdvanceCloses(softly, entry.getKey(), entry.getValue());
            }
            softly.assertThat(seen).isGreaterThanOrEqualTo(6);
        });
    }

    private static int checkAdvanceCloses(final SoftAssertions softly, final String key, final JsonObject vector) {
        int seen = 0;
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            final JsonObject stepObject = step.getAsJsonObject();
            if (!Objects.equals(stepObject.get("kind").getAsString(), "advance")) {
                continue;
            }
            for (final JsonElement item : stepObject.getAsJsonArray("send")) {
                final JsonObject frame = item.getAsJsonObject();
                if (Objects.equals(frame.get("type").getAsString(), "CLOSE")) {
                    seen++;
                    final String expected = expectedCloseCode(vector);
                    softly.assertThat(frame.get("error_code").getAsString())
                            .as(key)
                            .isEqualTo(expected);
                }
            }
        }
        return seen;
    }

    private static String expectedCloseCode(final JsonObject vector) {
        return declaresAuthTimeout(vector)
                ? "UNAUTHENTICATED"
                : declaresCredentialExpiry(vector) ? "NO_ERROR" : "UNRESPONSIVE";
    }

    private static boolean declaresAuthTimeout(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        return setup.has("config") && setup.getAsJsonObject("config").has("auth_timeout_ms");
    }

    private static boolean declaresCredentialExpiry(final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        return setup.has("auth") && setup.getAsJsonObject("auth").has("lifetime_seconds");
    }

    @Test
    void aVectorReceivesResetWithEachCloseOnlyCodeAndGivesInternal() {
        final JsonObject vector =
                RawVectors.byKey().get("streams/reset-received-with-close-only-error-codes-gives-internal");
        assertSoftly(softly -> {
            softly.assertThat(vector).isNotNull();
            if (vector == null) {
                return;
            }
            final List<String> hexes = new ArrayList<>();
            int internal = 0;
            for (final JsonElement step : vector.getAsJsonArray("steps")) {
                final JsonObject stepObject = step.getAsJsonObject();
                if (Objects.equals(stepObject.get("kind").getAsString(), "recv")) {
                    final String hex = stepObject.get("hex").getAsString();
                    hexes.add(hex.substring(hex.length() - 8));
                }
                for (final JsonElement eventElement : stepObject.getAsJsonArray("events")) {
                    final JsonObject event = eventElement.getAsJsonObject();
                    if (Objects.equals(event.get("event").getAsString(), "result")) {
                        softly.assertThat(event.get("status").getAsString()).isEqualTo("INTERNAL");
                        softly.assertThat(event.get("certainty").getAsString()).isEqualTo("unknown");
                        internal++;
                    }
                }
            }
            softly.assertThat(hexes).containsExactly("00000005", "00000006", "00000007");
            softly.assertThat(internal).isEqualTo(3);
            softly.assertThat(sectionsOf("streams/reset-received-with-close-only-error-codes-gives-internal", vector))
                    .contains("4.4");
        });
    }

    private static List<String> sectionsOf(final String key, final JsonObject vector) {
        return RequirementIndex.ofSpecification().sectionsOf(key, RawVectors.requirementsOf(vector));
    }

    @Test
    void reservedErrorCodeVectorUsesTheFirstReservedValue() {
        final JsonObject vector =
                RawVectors.byKey().get("streams/reset-received-with-reserved-error-code-gives-internal");
        final String hex = vector.getAsJsonArray("steps")
                .get(1)
                .getAsJsonObject()
                .get("hex")
                .getAsString();
        final List<String> sections =
                sectionsOf("streams/reset-received-with-reserved-error-code-gives-internal", vector);
        assertSoftly(softly -> {
            softly.assertThat(hex).endsWith("00000008");
            softly.assertThat(sections).contains("2.5.2");
        });
    }
}
