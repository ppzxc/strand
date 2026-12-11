package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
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
            final List<Map.Entry<String, JsonObject>> clients = RawVectors.byKey().entrySet().stream()
                    .filter(entry -> Objects.equals(
                            entry.getValue()
                                    .getAsJsonObject(AuthVectorsTest.SETUP_FIELD)
                                    .get("role")
                                    .getAsString(),
                            "client"))
                    .collect(Collectors.toList());
            for (final Map.Entry<String, JsonObject> entry : clients) {
                final List<List<String>> stepsWithAck = StreamSupport.stream(
                                entry.getValue()
                                        .getAsJsonArray(AuthVectorsTest.STEPS_FIELD)
                                        .spliterator(),
                                false)
                        .map(JsonElement::getAsJsonObject)
                        .map(AuthVectorsTest::sentFrames)
                        .filter(sent -> sent.contains("HELLO(ACK)"))
                        .collect(Collectors.toList());
                seen += stepsWithAck.size();
                for (final List<String> sent : stepsWithAck) {
                    final int helloAckIndex = sent.indexOf("HELLO(ACK)");
                    softly.assertThat(sent.subList(helloAckIndex + 1, sent.size()))
                            .as(entry.getKey())
                            .startsWith("AUTH");
                }
            }
            softly.assertThat(seen).isGreaterThanOrEqualTo(10);
        });
    }

    @Test
    void aServerNeverSendsAnythingButAuthAckBeforeTheGateOpens() {
        assertSoftly(softly -> {
            final int seen = RawVectors.byKey().entrySet().stream()
                    .filter(entry -> {
                        final JsonObject setup = entry.getValue().getAsJsonObject(AuthVectorsTest.SETUP_FIELD);
                        return Objects.equals(setup.get("role").getAsString(), "server")
                                && !setup.get("established").getAsBoolean();
                    })
                    .mapToInt(entry -> AuthVectorsTest.checkServerGate(softly, entry.getKey(), entry.getValue()))
                    .sum();
            softly.assertThat(seen).isGreaterThanOrEqualTo(3);
        });
    }
}
