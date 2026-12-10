package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ExampleHexFramesHave20ByteHeadersAndConsistentLengthTest {

    @Test
    void exampleHexFramesHave20ByteHeadersAndConsistentLength() throws IOException {
        final List<String> blocks = SpecFinalizationTest.exampleBlocks();
        assertSoftly(softly -> {
            int frames = 0;
            for (final String block : blocks) {
                for (final JsonElement vector :
                        JsonParser.parseString(block).getAsJsonObject().getAsJsonArray("vectors")) {
                    final List<JsonObject> framesWithHex = StreamSupport.stream(
                                    vector.getAsJsonObject()
                                            .getAsJsonArray("steps")
                                            .spliterator(),
                                    false)
                            .map(JsonElement::getAsJsonObject)
                            .filter(step -> step.has("hex"))
                            .collect(Collectors.toList());
                    for (final JsonObject frame : framesWithHex) {
                        frames += SpecFinalizationTest.checkExampleFrames(softly, frame);
                    }
                }
            }
            softly.assertThat(frames).isGreaterThanOrEqualTo(8);
        });
    }

    @Test
    void exampleResultsCarryCertaintyAndCloseCarriesLastStreamId() throws IOException {
        final List<String> blocks = SpecFinalizationTest.exampleBlocks();
        assertSoftly(softly -> {
            int results = 0;
            int closes = 0;
            for (final String block : blocks) {
                for (final JsonElement vector :
                        JsonParser.parseString(block).getAsJsonObject().getAsJsonArray("vectors")) {
                    for (final JsonElement step : vector.getAsJsonObject().getAsJsonArray("steps")) {
                        final JsonObject stepObject = step.getAsJsonObject();
                        results += SpecFinalizationTest.checkResultCertainty(softly, stepObject);
                        closes += SpecFinalizationTest.checkCloseStreamId(softly, stepObject);
                    }
                }
            }
            softly.assertThat(results).isGreaterThanOrEqualTo(1);
            softly.assertThat(closes).isGreaterThanOrEqualTo(1);
        });
    }
}
