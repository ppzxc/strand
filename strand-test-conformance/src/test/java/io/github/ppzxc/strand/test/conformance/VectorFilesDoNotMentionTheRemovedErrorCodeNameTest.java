package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class VectorFilesDoNotMentionTheRemovedErrorCodeNameTest {

    @Test
    void vectorFilesDoNotMentionTheRemovedErrorCodeName() throws IOException {
        for (final Path file : RawVectors.files()) {
            assertThat(String.join("\n", Files.readAllLines(file, StandardCharsets.UTF_8)))
                    .as("%s", file.getFileName())
                    .doesNotContain("OVERLOAD");
        }
    }

    @Test
    void vectorFilesAreNamedByTheNewNames() throws IOException {
        final List<String> names = RawVectors.files().stream()
                .map(path -> Objects.requireNonNull(path.getFileName()).toString())
                .collect(Collectors.toList());

        assertSoftly(softly -> {
            softly.assertThat(names).contains("backpressure.json", "streams.json");
            softly.assertThat(names).doesNotContain("pending-bytes.json", "stream-boundaries.json");
        });
    }

    @Test
    void idsDoNotUseRemovedConcepts() throws IOException {
        for (final String id : VectorRevisionTest.allIds()) {
            for (final String word : VectorRevisionTest.REMOVED_ID_WORDS) {
                assertThat(id).as(id).doesNotContain(word);
            }
        }
    }
}
