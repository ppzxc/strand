package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class StepKindTest {

    private static JsonObject json(final String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static StepKind kind(final String name) {
        return StepKind.of(json("{\"kind\":\"" + name + "\"}"));
    }

    @Test
    void shapesAreDerivedFromTheDefinitions() {
        assertSoftly(softly -> {
            softly.assertThat(StepKind.SHAPES_BY_NAME.keySet())
                    .containsExactlyInAnyOrder(
                            "recv",
                            "recv_message",
                            "ping",
                            "request",
                            "respond",
                            "cancel",
                            "close",
                            "credential_expired",
                            "credential_revoked",
                            "advance",
                            "disconnect");
            softly.assertThat(StepKind.SHAPES_BY_NAME.get("advance").names())
                    .containsExactlyInAnyOrder("kind", "send", "events", "ms");
        });
    }

    @Test
    void timingTraitsAreDefinedPerKind() {
        assertSoftly(softly -> {
            softly.assertThat(kind("advance").advancesTime()).isTrue();
            softly.assertThat(kind("request").advancesTime()).isFalse();
            softly.assertThat(kind("disconnect").endsConnection()).isTrue();
            softly.assertThat(kind("close").endsConnection()).isFalse();
            softly.assertThat(kind("recv").inbound()).isEqualTo(StepKind.Inbound.STREAM);
            softly.assertThat(kind("recv_message").inbound()).isEqualTo(StepKind.Inbound.MESSAGE);
            softly.assertThat(kind("request").inbound()).isEqualTo(StepKind.Inbound.NONE);
            softly.assertThat(kind("ping").sendsPing()).isTrue();
        });
    }

    @Test
    void transportRestrictionIsDefinedPerKind() {
        assertSoftly(softly -> {
            softly.assertThat(kind("recv").onlyOnTransport()).isEqualTo("tcp");
            softly.assertThat(kind("recv_message").onlyOnTransport()).isEqualTo("websocket");
            softly.assertThat(kind("cancel").onlyOnTransport()).isNull();
        });
    }

    @Test
    void unknownKindIsRejected() {
        assertThatThrownBy(() -> kind("nope")).isInstanceOf(IllegalArgumentException.class);
    }
}
