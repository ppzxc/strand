package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AuthVectorsTest {

    private static final String SETUP_FIELD = "setup";
    private static final String STEPS_FIELD = "steps";

    private static final List<String> REQUIRED = Arrays.asList(
            "auth/server-auth-anonymous-passes-and-gate-opens",
            "auth/server-auth-with-credentials-passes",
            "auth/client-auth-passes-and-gate-opens",
            "auth/client-auth-ack-ignores-unknown-identifier",
            "auth/server-wrong-credentials-closes-unauthenticated",
            "auth/server-unknown-mechanism-closes-unauthenticated",
            "auth/server-auth-wait-times-out-closes-unauthenticated",
            "auth/server-auth-wait-is-cancelled-by-auth",
            "auth/client-receives-unauthenticated-close",
            "auth/client-auth-ack-wait-times-out-closes-unresponsive",
            "auth/server-ping-before-auth-closes",
            "auth/server-reset-before-auth-closes",
            "auth/server-application-frame-before-auth-closes",
            "auth/client-ping-before-auth-ack-closes",
            "auth/client-application-frame-before-auth-ack-closes",
            "auth/server-sends-no-request-before-auth-passes",
            "auth/client-sends-no-request-before-auth-ack",
            "auth/auth-before-peer-ack-closes",
            "auth/server-auth-empty-payload-closes",
            "auth/server-auth-mechanism-length-zero-closes",
            "auth/server-auth-mechanism-length-above-twenty-closes",
            "auth/server-auth-mechanism-longer-than-payload-closes",
            "auth/server-auth-mechanism-with-lowercase-closes",
            "auth/server-auth-stream-id-nonzero-closes",
            "auth/client-auth-ack-payload-not-multiple-of-six-closes",
            "auth/client-auth-ack-duplicate-identifier-closes",
            "auth/server-receives-auth-ack-closes",
            "auth/client-receives-auth-closes",
            "auth/server-second-auth-closes",
            "auth/client-second-auth-ack-closes",
            "auth/websocket-auth-passes",
            "auth/server-auth-transient-failure-closes-internal-error",
            "auth/server-auth-revoked-closes-unauthenticated",
            "auth/server-auth-expiry-closes-no-error-after-lifetime",
            "auth/server-auth-expired-notification-closes-no-error",
            "auth/server-auth-expired-before-revoked-first-notification-wins",
            "auth/server-auth-revoked-before-expired-first-notification-wins");

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The test section map is populated once in static setup and read afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final Map<String, String> FRAME_SECTIONS = new HashMap<>();

    private static JsonObject vector(final String key) {
        final JsonObject vector = RawVectors.byKey().get(key);
        assertThat(vector).as(key).isNotNull();
        return vector;
    }

    @Test
    void everyRequiredAuthVectorExists() {
        assertThat(REQUIRED).isNotEmpty();
        for (final String key : REQUIRED) {
            vector(key);
        }
    }

    @Test
    void theAuthFileHoldsNothingBesidesTheRequiredVectors() {
        final List<String> inFile = new ArrayList<>();
        for (final String key : RawVectors.byKey().keySet()) {
            if (key.startsWith("auth/")) {
                inFile.add(key);
            }
        }
        assertThat(inFile).containsExactlyInAnyOrderElementsOf(REQUIRED);
    }

    static {
        FRAME_SECTIONS.put("auth/client-receives-unauthenticated-close", "3.5");
        FRAME_SECTIONS.put("auth/server-auth-stream-id-nonzero-closes", "2.2.5");
    }

    @Test
    void everyAuthVectorPointsToTheAuthSectionsOrTheFramesItChecks() {
        final RequirementIndex index = RequirementIndex.ofSpecification();
        assertSoftly(softly -> {
            for (final String key : REQUIRED) {
                final List<String> sections = index.sectionsOf(key, RawVectors.requirementsOf(vector(key)));
                if (FRAME_SECTIONS.containsKey(key)) {
                    softly.assertThat(sections).as(key).contains(FRAME_SECTIONS.get(key));
                } else {
                    softly.assertThat(sections).as(key).anyMatch(section -> section.startsWith("3.3"));
                }
            }
        });
    }

    @Test
    void theWebSocketAuthVectorUsesBinaryMessages() {
        final JsonObject vector = vector("auth/websocket-auth-passes");
        assertSoftly(softly -> {
            softly.assertThat(
                            vector.getAsJsonObject(SETUP_FIELD).get("transport").getAsString())
                    .isEqualTo("websocket");
            for (final JsonElement step : vector.getAsJsonArray(STEPS_FIELD)) {
                softly.assertThat(step.getAsJsonObject().get("kind").getAsString())
                        .isEqualTo("recv_message");
            }
        });
    }

    @Test
    void theAuthWaitTimeoutVectorUsesAuthTimeoutMsAndTheClockOnly() {
        final JsonObject vector = vector("auth/server-auth-wait-times-out-closes-unauthenticated");
        final JsonObject last = vector.getAsJsonArray(STEPS_FIELD)
                .get(vector.getAsJsonArray(STEPS_FIELD).size() - 1)
                .getAsJsonObject();
        assertSoftly(softly -> {
            softly.assertThat(vector.getAsJsonObject(SETUP_FIELD)
                            .getAsJsonObject("config")
                            .has("auth_timeout_ms"))
                    .isTrue();
            softly.assertThat(last.get("kind").getAsString()).isEqualTo("advance");
            softly.assertThat(last.getAsJsonArray("send")
                            .get(0)
                            .getAsJsonObject()
                            .get("error_code")
                            .getAsString())
                    .isEqualTo("UNAUTHENTICATED");
        });
    }

    @Test
    void rejectionVectorsSetTheAcceptedCredentialsInSetupAuth() {
        final JsonObject setup = vector("auth/server-wrong-credentials-closes-unauthenticated")
                .getAsJsonObject(SETUP_FIELD)
                .getAsJsonObject("auth");
        assertSoftly(softly -> {
            softly.assertThat(setup.get("mechanism").getAsString()).isEqualTo("PLAIN");
            softly.assertThat(setup.get("credentials").getAsString()).isNotEmpty();
        });
    }

    @Test
    void noVectorTreatsType0005AsAReservedControlType() {
        final Map<String, JsonObject> all = RawVectors.byKey();
        assertSoftly(softly -> {
            softly.assertThat(all).doesNotContainKey("control-frames/reserved-type-0005-is-ignored");
            softly.assertThat(all).containsKey("control-frames/reserved-type-0006-is-ignored");
            softly.assertThat(typeAt("control-frames/reserved-type-0006-is-ignored", 0))
                    .isEqualTo("0006");
            softly.assertThat(typeAt("hello-establishment/ack-gate-allows-reserved-control-type", 2))
                    .isEqualTo("0006");
            softly.assertThat(typeAt("hello-establishment/server-first-frame-reserved-control-type-closes-silently", 1))
                    .isEqualTo("0006");
        });
    }

    private static String typeAt(final String key, final int step) {
        final String hex = vector(key)
                .getAsJsonArray(STEPS_FIELD)
                .get(step)
                .getAsJsonObject()
                .get("hex")
                .getAsString();
        return Bytes.compactHex(hex).substring(8, 12);
    }

    @Test
    void vectorsThatNoLongerHoldAreGone() {
        final Map<String, JsonObject> all = RawVectors.byKey();
        for (final String key : Arrays.asList(
                "hello-establishment/server-sends-after-acking-client-hello-without-waiting-for-ack",
                "hello-establishment/server-sends-ping-after-acking-client-hello",
                "hello-establishment/ack-gate-while-closing-closes-without-close-frame",
                "ack-timeout/hello-ack-timeout-while-closing-closes-without-close-frame")) {
            assertThat(all).as(key).doesNotContainKey(key);
        }
    }

    @Test
    void everyClientStepThatSendsHelloAckSendsAuthRightAfter() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                final JsonObject setup = entry.getValue().getAsJsonObject(SETUP_FIELD);
                if (!Objects.equals(setup.get("role").getAsString(), "client")) {
                    continue;
                }
                for (final JsonElement step : entry.getValue().getAsJsonArray(STEPS_FIELD)) {
                    final List<String> sent = sentFrames(step.getAsJsonObject());
                    final int helloAckIndex = sent.indexOf("HELLO(ACK)");
                    if (helloAckIndex >= 0) {
                        seen++;
                        softly.assertThat(sent.subList(helloAckIndex + 1, sent.size()))
                                .as(entry.getKey())
                                .startsWith("AUTH");
                    }
                }
            }
            softly.assertThat(seen).isGreaterThanOrEqualTo(10);
        });
    }

    private static List<String> sentFrames(final JsonObject step) {
        final List<String> sent = new ArrayList<>();
        for (final JsonElement item : step.getAsJsonArray("send")) {
            final JsonObject frame = item.getAsJsonObject();
            final String type = frame.get("type").getAsString();
            final boolean ack = VectorSchema.hasFlag(frame, "ACK");
            sent.add(type + (ack ? "(ACK)" : ""));
        }
        return sent;
    }

    @Test
    void aServerNeverSendsAnythingButAuthAckBeforeTheGateOpens() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                final JsonObject setup = entry.getValue().getAsJsonObject(SETUP_FIELD);
                if (!Objects.equals(setup.get("role").getAsString(), "server")
                        || setup.get("established").getAsBoolean()) {
                    continue;
                }
                seen += checkServerGate(softly, entry.getKey(), entry.getValue());
            }
            softly.assertThat(seen).isGreaterThanOrEqualTo(3);
        });
    }

    private static int checkServerGate(final SoftAssertions softly, final String key, final JsonObject vector) {
        boolean gateOpen = false;
        int seen = 0;
        for (final JsonElement step : vector.getAsJsonArray(STEPS_FIELD)) {
            for (final JsonElement item : step.getAsJsonObject().getAsJsonArray("send")) {
                final JsonObject frame = item.getAsJsonObject();
                final String type = frame.get("type").getAsString();
                final boolean ack = VectorSchema.hasFlag(frame, "ACK");
                if (Objects.equals(type, "AUTH") && ack) {
                    gateOpen = true;
                    seen++;
                    continue;
                }
                if (!gateOpen) {
                    softly.assertThat(type)
                            .as("%s: AUTH 관문 통과 전에 서버가 보낸 프레임", key)
                            .isIn("PREFACE", "HELLO", "CLOSE", "WEBSOCKET_CLOSE");
                }
            }
        }
        return seen;
    }
}
