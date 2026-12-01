package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@NullMarked
class RawVectorsTest {

    @Test
    void invalidJsonRetainsTheParserCause() {
        assertThatThrownBy(() -> StrictJson.read("broken.json", "{"))
                .as("invalid JSON retains its parser cause")
                .isInstanceOf(InvalidVectorException.class)
                .hasCauseInstanceOf(IOException.class);
    }

    private static JsonObject vector(final String vectorId) {
        return JsonParser.parseString("{\"id\":\"" + vectorId + "\"}").getAsJsonObject();
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is local to one duplicate-key test.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void aDuplicateKeyIsRejected() {
        final Map<String, JsonObject> target = new LinkedHashMap<>();
        RawVectors.put(target, "f/a", vector("a"));

        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> RawVectors.put(target, "f/a", vector("a")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("f/a");
            softly.assertThat(target).hasSize(1);
        });
    }

    @Test
    void filesAreServedFromTheCachePerVectorDirectory() {
        assertThat(RawVectors.files()).isSameAs(RawVectors.files());
    }

    @Test
    void vectorsOfAFileAreServedFromTheCache() {
        final List<Path> files = RawVectors.files();
        assertSoftly(softly -> {
            softly.assertThat(files).isNotEmpty();
            if (!files.isEmpty()) {
                final Path file = files.get(0);
                softly.assertThat(RawVectors.vectors(file)).isSameAs(RawVectors.vectors(file));
            }
        });
    }

    @Test
    void aChangedVectorDirectoryIsReadAgain(@TempDir final Path other) throws IOException {
        Files.write(other.resolve("only.json"), "{\"vectors\":[{\"id\":\"x\"}]}".getBytes(StandardCharsets.UTF_8));
        final String original = System.getProperty(VectorSuite.VECTORS_DIR_PROP);
        final List<Path> before = RawVectors.files();
        assertSoftly(softly -> {
            try {
                System.setProperty(VectorSuite.VECTORS_DIR_PROP, other.toString());

                softly.assertThat(RawVectors.files()).isNotEqualTo(before).hasSize(1);
                softly.assertThat(RawVectors.byKey()).containsOnlyKeys("only/x");
            } finally {
                if (original == null) {
                    System.clearProperty(VectorSuite.VECTORS_DIR_PROP);
                } else {
                    System.setProperty(VectorSuite.VECTORS_DIR_PROP, original);
                }
            }
            softly.assertThat(RawVectors.files()).isEqualTo(before);
        });
    }
}
