package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DynamicTest;

@NullMarked
final class VectorLoaderSamples {
    private VectorLoaderSamples() {}

    static Stream<DynamicTest> assertTests(final List<DynamicTest> tests) {
        assertThat(tests).isNotEmpty();
        return tests.stream();
    }

    static String invalidVectorMessage(final String json) {
        try {
            VectorLoader.parse("x.json", json);
            throw new AssertionError("expected an invalid vector");
        } catch (InvalidVectorException failure) {
            return Objects.requireNonNull(failure.getMessage());
        }
    }

    static List<ConformanceVector> parseStatus(final int status) {
        return VectorLoader.parse(
                "x.json",
                VectorLoaderCases.fileWithStep("\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":" + status
                        + ",\"send\":[],\"events\":[]"));
    }

    static List<ConformanceVector> parseErrorCode(final String code) {
        return VectorLoader.parse(
                "x.json",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"close\",\"error_code\":" + code + ",\"send\":[],\"events\":[]"));
    }

    static String setupWith(final String extraFields) {
        return VectorLoaderCases.fileWithSetup("{\"role\":\"server\",\"established\":true," + extraFields + "}");
    }

    static String clientSetupWith(final String extraFields) {
        return VectorLoaderCases.fileWithSetup("{\"role\":\"client\",\"established\":true," + extraFields + "}");
    }

    static String fileWithTransportAndStep(final String transport, final String step) {
        return VectorLoaderCases.file(VectorLoaderCases.vector(
                "a",
                "[\"req-a-b\"]",
                "{\"role\":\"server\",\"established\":true,\"transport\":\"" + transport + "\"}",
                "[" + step + "]"));
    }

    static String fileWithEstablished(final boolean established, final String... steps) {
        return VectorLoaderDocuments.fileWithRole("server", established, steps);
    }
}
