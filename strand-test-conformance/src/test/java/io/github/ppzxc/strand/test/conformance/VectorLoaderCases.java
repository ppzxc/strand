package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DynamicTest;

@NullMarked
final class VectorLoaderCases {
    private VectorLoaderCases() {}

    static String vector(final String vectorId, final String requirements, final String setup, final String steps) {
        return "{\"id\":\"" + vectorId + "\",\"description\":\"d\",\"requirements\":" + requirements + ",\"setup\":"
                + setup + ",\"steps\":" + steps + "}";
    }

    static String file(final String... vectors) {
        return "{\"format\":2,\"vectors\":[" + String.join(",", vectors) + "]}";
    }

    static String fileWithStep(final String stepFields) {
        return file(vector("a", "[\"req-a-b\"]", VectorLoaderTest.SETUP, "[{" + stepFields + "}]"));
    }

    static String fileWithSetup(final String setup) {
        return file(vector("a", "[\"req-a-b\"]", setup, "[" + VectorLoaderTest.STEP + "]"));
    }

    static String recvWithSend(final String frame) {
        return fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[" + frame + "],\"events\":[]");
    }

    static String recvWithEvent(final String event) {
        return fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[" + event + "]");
    }

    static String withRequirements(final String requirements) {
        return vector("a", requirements, VectorLoaderTest.SETUP, "[" + VectorLoaderTest.STEP + "]");
    }

    static DynamicTest rejected(final String name, final String json, final String... messageParts) {
        return DynamicTest.dynamicTest(
                name,
                () -> assertThatThrownBy(() -> VectorLoader.parse("x.json", json))
                        .isInstanceOf(InvalidVectorException.class)
                        .hasMessageContaining("x.json")
                        .hasMessageContainingAll(messageParts));
    }
}
