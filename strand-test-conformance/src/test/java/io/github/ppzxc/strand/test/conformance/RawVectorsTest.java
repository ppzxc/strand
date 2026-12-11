package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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

    private static void withVectorDirectory(
            final Path directory, final @Nullable String original, final Runnable action) {
        try {
            System.setProperty(VectorSuite.VECTORS_DIR_PROP, directory.toString());
            action.run();
        } finally {
            if (original == null) {
                System.clearProperty(VectorSuite.VECTORS_DIR_PROP);
            } else {
                System.setProperty(VectorSuite.VECTORS_DIR_PROP, original);
            }
        }
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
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
            files.stream()
                    .limit(1)
                    .forEach(file -> softly.assertThat(RawVectors.vectors(file)).isSameAs(RawVectors.vectors(file)));
        });
    }

    @Test
    void aChangedVectorDirectoryIsReadAgain(@TempDir final Path other) throws IOException {
        Files.write(other.resolve("only.json"), "{\"vectors\":[{\"id\":\"x\"}]}".getBytes(StandardCharsets.UTF_8));
        final String original = System.getProperty(VectorSuite.VECTORS_DIR_PROP);
        final List<Path> before = RawVectors.files();
        assertSoftly(softly -> {
            withVectorDirectory(other, original, () -> {
                softly.assertThat(RawVectors.files()).isNotEqualTo(before).hasSize(1);
                softly.assertThat(RawVectors.byKey()).containsOnlyKeys("only/x");
            });
            softly.assertThat(RawVectors.files()).isEqualTo(before);
        });
    }
}
