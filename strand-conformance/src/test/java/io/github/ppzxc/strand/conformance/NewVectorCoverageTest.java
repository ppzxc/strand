package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NewVectorCoverageTest {

    private static final String SETUP_FIELD = "setup";
    private static final String STEPS_FIELD = "steps";
    private static final String CONFIG_FIELD = "config";

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map assembles requirement coverage on one test thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Map<Integer, List<String>> required() throws IOException {
        final Map<Integer, List<String>> result = new LinkedHashMap<>();
        for (final String line : UncoveredRequirements.dataLines("/required-vectors.txt")) {
            final int separator = line.indexOf(' ');
            final int requirementNumber = Integer.parseInt(line.substring("B-".length(), separator));
            result.computeIfAbsent(requirementNumber, k -> new ArrayList<>()).add(line.substring(separator + 1));
        }
        return result;
    }

    private static JsonObject vector(final String key) {
        final JsonObject vector = RawVectors.byKey().get(key);
        assertThat(vector).as(key).isNotNull();
        return vector;
    }

    @Test
    void everyBItemExceptTheExcludedOnesHasVectors() throws IOException {
        final TreeSet<Integer> expected = new TreeSet<>();
        for (int n = 1; n <= 32; n++) {
            if (n != 28 && n != 32) {
                expected.add(n);
            }
        }
        assertThat(required().keySet()).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void everyRequiredVectorExists() throws IOException {
        final Map<String, JsonObject> vectors = RawVectors.byKey();
        for (final Map.Entry<Integer, List<String>> entry : required().entrySet()) {
            for (final String key : entry.getValue()) {
                assertThat(vectors).as("B-%d의 %s", entry.getKey(), key).containsKey(key);
            }
        }
    }

    @Test
    void aVectorUsesKnownTypesAndExpectsUnimplementedWithoutClosing() {
        final JsonObject vector = vector("request-checks/unknown-type-request-is-answered-unimplemented");
        assertSoftly(softly -> {
            softly.assertThat(vector.getAsJsonObject(SETUP_FIELD).has("known_types"))
                    .isTrue();
            softly.assertThat(sentFrames(vector)).contains("258/UNIMPLEMENTED").noneMatch(f -> f.startsWith("CLOSE/"));
            softly.assertThat(eventNames(vector)).doesNotContain("closed").contains("request_received");
        });
    }

    private static List<String> sentFrames(final JsonObject vector) {
        final List<String> frames = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray(STEPS_FIELD)) {
            for (final JsonElement f : step.getAsJsonObject().getAsJsonArray("send")) {
                final JsonObject frame = f.getAsJsonObject();
                final String detail = frame.has("status")
                        ? frame.get("status").getAsString()
                        : frame.has("error_code") ? frame.get("error_code").getAsString() : "";
                frames.add(frame.get("type").getAsString() + "/" + detail);
            }
        }
        return frames;
    }

    private static List<String> eventNames(final JsonObject vector) {
        final List<String> names = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray(STEPS_FIELD)) {
            for (final JsonElement e : step.getAsJsonObject().getAsJsonArray("events")) {
                names.add(e.getAsJsonObject().get("event").getAsString());
            }
        }
        return names;
    }

    @Test
    void aVectorUsesTheWebSocketTransport() {
        final JsonObject setup =
                vector("websocket/established-ping-is-acknowledged").getAsJsonObject(SETUP_FIELD);
        final List<String> kinds = new ArrayList<>();
        for (final JsonElement step :
                vector("websocket/established-ping-is-acknowledged").getAsJsonArray(STEPS_FIELD)) {
            kinds.add(step.getAsJsonObject().get("kind").getAsString());
        }
        assertSoftly(softly -> {
            softly.assertThat(setup.get("transport").getAsString()).isEqualTo("websocket");
            softly.assertThat(kinds).contains("recv_message").doesNotContain("recv");
        });
    }

    @Test
    void aVectorUsesNextStreamIdForNumberExhaustion() {
        final JsonObject client = vector("streams/exhaustion-after-last-number-sends-close-client")
                .getAsJsonObject(SETUP_FIELD);
        final JsonObject server = vector("streams/exhaustion-after-last-number-sends-close-server")
                .getAsJsonObject(SETUP_FIELD);
        assertSoftly(softly -> {
            softly.assertThat(client.get("next_stream_id").getAsString()).isEqualTo("9223372036854775807");
            softly.assertThat(server.get("next_stream_id").getAsString()).isEqualTo("9223372036854775806");
        });
    }

    @Test
    void aVectorUsesPingStepWithAckTimeout() {
        final JsonObject vector = vector("ack-timeout/ping-ack-timeout-before-and-after-limit");
        final List<String> kinds = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray(STEPS_FIELD)) {
            kinds.add(step.getAsJsonObject().get("kind").getAsString());
        }
        assertSoftly(softly -> {
            softly.assertThat(vector.getAsJsonObject(SETUP_FIELD)
                            .getAsJsonObject(CONFIG_FIELD)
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
                final JsonObject vector = entry.getValue();
                final JsonObject setup = vector.getAsJsonObject(SETUP_FIELD);
                final boolean hasAckTimeout = (setup.has(CONFIG_FIELD)
                                && setup.getAsJsonObject(CONFIG_FIELD).has("ack_timeout_ms"))
                        || entry.getKey().contains("ack-timeout");
                if (hasAckTimeout) {
                    declared++;
                    softly.assertThat(AckWaits.startsAnyWait(vector))
                            .as("%s: 확인 대기 시작(HELLO/PING 송신)을 해석할 수 없다", entry.getKey())
                            .isTrue();
                    softly.assertThat(AckWaits.hasAdvance(vector))
                            .as("%s: 확인 대기 한도를 보려면 advance 단계가 있어야 한다", entry.getKey())
                            .isTrue();
                }
                final boolean hasAuthTimeout = (setup.has(CONFIG_FIELD)
                                && setup.getAsJsonObject(CONFIG_FIELD).has("auth_timeout_ms"))
                        || entry.getKey().contains("auth-wait");
                if (hasAuthTimeout) {
                    softly.assertThat(AckWaits.startsAuthWait(vector))
                            .as("%s: AUTH 대기 시작(서버의 ACK HELLO 송신이나 클라이언트의 AUTH 송신)을 해석할 수 없다", entry.getKey())
                            .isTrue();
                    softly.assertThat(AckWaits.hasAdvance(vector))
                            .as("%s: AUTH 대기 한도를 보려면 advance 단계가 있어야 한다", entry.getKey())
                            .isTrue();
                }
                if (AckWaits.startsAnyWait(vector) && AckWaits.hasAdvance(vector)) {
                    softly.assertThat(AckWaits.isAtLimit(vector))
                            .as("%s: 한도에 정확히 닿으면 안 된다", entry.getKey())
                            .isFalse();
                    softly.assertThat(AckWaits.maxLimitsCrossedInOneAdvance(vector))
                            .as("%s: 한 단계에서 두 대기가 한도를 넘으면 안 된다", entry.getKey())
                            .isLessThanOrEqualTo(1);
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
                softly.assertThat(sentFrames(vector(key))).as(key).containsExactly("RESET/REFUSED");
            }
            for (final String key : Arrays.asList(
                    "request-checks/closing-drops-unknown-type-request",
                    "request-checks/closing-drops-bad-extension-value-request",
                    "request-checks/closing-drops-unknown-type-with-bad-extension-value")) {
                softly.assertThat(sentFrames(vector(key))).as(key).isEmpty();
            }
            softly.assertThat(sentFrames(vector("request-checks/unknown-type-precedes-bad-extension-value")))
                    .containsExactly("258/UNIMPLEMENTED");
            softly.assertThat(sentFrames(vector("request-checks/timeout-length-three-is-invalid-argument")))
                    .containsExactly("257/INVALID_ARGUMENT");
        });
    }

    @Test
    void applicationCloseAfterAnyCloseSendsNothing() {
        assertSoftly(softly -> {
            for (final String key : Arrays.asList(
                    "close-races/application-close-after-close-sent-sends-nothing",
                    "close-races/application-close-after-close-received-sends-nothing")) {
                final JsonArray steps = vector(key).getAsJsonArray(STEPS_FIELD);
                final JsonObject last = steps.get(steps.size() - 1).getAsJsonObject();
                softly.assertThat(last.get("kind").getAsString()).isEqualTo("close");
                softly.assertThat(last.getAsJsonArray("send")).isEmpty();
            }
        });
    }
}
