package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EventKindTest {

    private static JsonObject json(final String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void shapesAreDerivedFromTheDefinitions() {
        assertSoftly(softly -> {
            softly.assertThat(EventKind.shapesByName().keySet())
                    .containsExactlyInAnyOrder("result", "request_received", "closed");
            softly.assertThat(EventKind.shapesByName().get("result").names())
                    .containsExactlyInAnyOrder("event", "stream_id", "status", "certainty");
        });
    }

    @Test
    void everyDefinedKindIsSupportedAndOthersAreNot() {
        assertSoftly(softly -> {
            softly.assertThat(Arrays.asList("result", "request_received", "closed"))
                    .allMatch(EventKind::isSupported);
            softly.assertThat(EventKind.isSupported("authenticated")).isFalse();
        });
    }

    @Test
    void localResultIsRenderedWithoutStreamId() {
        assertThat(EventKind.expected(
                        json("{\"event\":\"result\",\"status\":\"UNAVAILABLE\",\"certainty\":\"not_processed\"}")))
                .isEqualTo("result stream_id=- status=UNAVAILABLE certainty=not_processed");
    }

    @Test
    void resultWithStreamIdAndNumericStatus() {
        assertThat(EventKind.expected(
                        json("{\"event\":\"result\",\"stream_id\":\"3\",\"status\":0,\"certainty\":\"response\"}")))
                .isEqualTo("result stream_id=3 status=OK certainty=response");
    }

    @Test
    void renderingIgnoresFieldsOutsideTheVectorFormat() {
        assertSoftly(softly -> {
            softly.assertThat(EventKind.expected(json("{\"event\":\"closed\",\"extra\":1}")))
                    .isEqualTo("closed");
            softly.assertThat(EventKind.expected(
                            json("{\"event\":\"request_received\",\"stream_id\":\"2\",\"type\":256,\"x\":1}")))
                    .isEqualTo("request_received stream_id=2 type=256");
        });
    }
}
