package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class FirstFormatDocumentExampleMatchesTheSameVectorInSampleJsonTest {

    @Test
    void firstFormatDocumentExampleMatchesTheSameVectorInSampleJson() throws IOException {
        final List<ConformanceVector> documented =
                VectorLoader.parse("doc-example-1.json", VectorLoaderDocuments.firstJsonBlockOfSection2());
        final Path sample = VectorSuite.defaultDirectory().resolve("sample.json");
        final List<ConformanceVector> shipped =
                VectorLoader.parse("sample.json", new String(Files.readAllBytes(sample), StandardCharsets.UTF_8));

        assertThat(VectorLoaderDocuments.comparableVectors(VectorLoaderDocuments.matchingVectors(documented, shipped)))
                .isNotEmpty()
                .containsExactlyElementsOf(VectorLoaderDocuments.comparableVectors(documented));
    }

    @Test
    void vectorKeepsItsOwnCopiesOfSetupAndSteps() {
        final ConformanceVector vector = VectorLoader.parse(
                        "x.json", VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR))
                .get(0);

        vector.setup().addProperty("role", "client");

        assertSoftly(softly -> {
            softly.assertThat(vector.setup().get("role").getAsString()).isEqualTo("server");
            softly.assertThatThrownBy(() -> vector.requirements().add("x"))
                    .isInstanceOf(UnsupportedOperationException.class);
            softly.assertThatThrownBy(() -> vector.steps().add(null)).isInstanceOf(UnsupportedOperationException.class);
        });
    }
}
