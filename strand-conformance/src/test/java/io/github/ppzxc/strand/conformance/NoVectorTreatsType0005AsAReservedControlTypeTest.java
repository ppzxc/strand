package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NoVectorTreatsType0005AsAReservedControlTypeTest {

    @Test
    void noVectorTreatsType0005AsAReservedControlType() {
        final Map<String, JsonObject> all = RawVectors.byKey();
        assertSoftly(softly -> {
            softly.assertThat(all).doesNotContainKey("control-frames/reserved-type-0005-is-ignored");
            softly.assertThat(all).containsKey("control-frames/reserved-type-0006-is-ignored");
            softly.assertThat(AuthVectorsTest.typeAt("control-frames/reserved-type-0006-is-ignored", 0))
                    .isEqualTo("0006");
            softly.assertThat(AuthVectorsTest.typeAt("hello-establishment/ack-gate-allows-reserved-control-type", 2))
                    .isEqualTo("0006");
            softly.assertThat(AuthVectorsTest.typeAt(
                            "hello-establishment/server-first-frame-reserved-control-type-closes-silently", 1))
                    .isEqualTo("0006");
        });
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
                final JsonObject setup = entry.getValue().getAsJsonObject(AuthVectorsTest.SETUP_FIELD);
                if (!Objects.equals(setup.get("role").getAsString(), "client")) {
                    continue;
                }
                for (final JsonElement step : entry.getValue().getAsJsonArray(AuthVectorsTest.STEPS_FIELD)) {
                    final List<String> sent = AuthVectorsTest.sentFrames(step.getAsJsonObject());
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

    @Test
    void aServerNeverSendsAnythingButAuthAckBeforeTheGateOpens() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                final JsonObject setup = entry.getValue().getAsJsonObject(AuthVectorsTest.SETUP_FIELD);
                if (!Objects.equals(setup.get("role").getAsString(), "server")
                        || setup.get("established").getAsBoolean()) {
                    continue;
                }
                seen += AuthVectorsTest.checkServerGate(softly, entry.getKey(), entry.getValue());
            }
            softly.assertThat(seen).isGreaterThanOrEqualTo(3);
        });
    }
}
