package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class VectorRevisionTest {

    private static final Path SPEC = RequirementIndex.specificationFile();

    private static final String[] REMOVED_KEYS = {
        "content_type", "content_types", "max_pending_bytes", "draining", "draining_retention_limit", "hello_timeout_ms"
    };

    private static final String[] ENUM_KEYS = {"type", "kind", "event", "status", "error_code", "flags"};

    private static final String[] REMOVED_ENUMS = {
        "END", "RESPONSE", "STREAM_CLOSED", "FRAME_SIZE_ERROR", "HELLO_TIMEOUT", "OVERLOAD"
    };

    private static final String[] REMOVED_ID_WORDS = {
        "frame-size-error",
        "hello-timeout",
        "pending-bytes",
        "pending-return",
        "draining",
        "stream-closed",
        "content-type"
    };

    private static boolean contains(final String[] values, final String value) {
        boolean contains = false;
        for (final String candidate : values) {
            if (candidate.equals(value)) {
                contains = true;
                break;
            }
        }
        return contains;
    }

    private static List<String> removedConceptPaths(final JsonElement root) {
        final List<String> found = new ArrayList<>();
        collectRemoved(root, "$", false, found);
        return found;
    }

    private static void collectRemoved(
            final JsonElement node, final String path, final boolean enumPosition, final List<String> found) {
        if (node.isJsonObject()) {
            for (final Entry<String, JsonElement> member :
                    node.getAsJsonObject().entrySet()) {
                final String child = path + "." + member.getKey();
                if (contains(REMOVED_KEYS, member.getKey())) {
                    found.add(child);
                }
                collectRemoved(member.getValue(), child, contains(ENUM_KEYS, member.getKey()), found);
            }
        } else if (node.isJsonArray()) {
            int index = 0;
            for (final JsonElement item : node.getAsJsonArray()) {
                collectRemoved(item, path + "[" + index + "]", enumPosition, found);
                index++;
            }
        } else if (enumPosition
                && node.getAsJsonPrimitive().isString()
                && contains(REMOVED_ENUMS, node.getAsString())) {
            found.add(path + "=" + node.getAsString());
        }
    }

    private static List<String> allIds() throws IOException {
        final List<String> ids = new ArrayList<>();
        for (final Path file : RawVectors.files()) {
            for (final JsonObject vector : RawVectors.vectors(file)) {
                ids.add(vector.get("id").getAsString());
            }
        }
        return ids;
    }

    private static List<String> deletedIds() throws IOException {
        return UncoveredRequirements.dataLines("/deleted-vector-ids.txt");
    }

    @Test
    void deletedVectorIdsAreAbsentFromEveryFile() throws IOException {
        final List<String> deleted = deletedIds();
        final List<String> ids = allIds();
        assertSoftly(softly -> {
            softly.assertThat(deleted).hasSize(67);
            softly.assertThat(ids).doesNotContainAnyElementsOf(deleted);
        });
    }

    @Test
    void removedConceptsDoNotAppearInVectorFiles() throws IOException {
        for (final Path file : RawVectors.files()) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                assertThat(removedConceptPaths(JsonParser.parseReader(reader)))
                        .as("%s", file.getFileName())
                        .isEmpty();
            }
        }
    }

    @Test
    void removedConceptCheckLooksAtKeysAndEnumPositionsOnly() {
        assertSoftly(softly -> {
            softly.assertThat(removedConceptPaths(JsonParser.parseString("{\"id\":\"draining-end\","
                            + "\"description\":\"draining 상태와 END, RESPONSE, HELLO_TIMEOUT를 말로만 언급\","
                            + "\"steps\":[{\"send\":[{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\"}]}]}")))
                    .isEmpty();
            softly.assertThat(removedConceptPaths(
                            JsonParser.parseString("{\"setup\":{\"local_hello\":{\"max_pending_bytes\":1}}}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(JsonParser.parseString("{\"setup\":{\"draining\":true}}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(JsonParser.parseString(
                            "{\"send\":[{\"type\":\"RESET\",\"error_code\":\"STREAM_CLOSED\"}]}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(JsonParser.parseString(
                            "{\"send\":[{\"type\":\"CLOSE\",\"error_code\":\"HELLO_TIMEOUT\"}]}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(
                            JsonParser.parseString("{\"send\":[{\"type\":\"CLOSE\",\"error_code\":\"OVERLOAD\"}]}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(
                            JsonParser.parseString("{\"send\":[{\"type\":256,\"flags\":[\"END\"]}]}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(JsonParser.parseString("{\"send\":[{\"type\":\"RESPONSE\"}]}")))
                    .hasSize(1);
            softly.assertThat(removedConceptPaths(
                            JsonParser.parseString("{\"send\":[{\"type\":256,\"status\":\"FRAME_SIZE_ERROR\"}]}")))
                    .hasSize(1);
        });
    }

    @Test
    void everyRequirementReferencePointsToAnExistingIdentifier() {
        final RequirementIndex index = RequirementIndex.ofSpecification();
        assertSoftly(softly -> {
            softly.assertThat(index.requirement("req-check-new-request-order")).isNotNull();
            for (final Path file : RawVectors.files()) {
                for (final JsonObject vector : RawVectors.vectors(file)) {
                    for (final String id : RawVectors.requirementsOf(vector)) {
                        softly.assertThat(index.requirement(id))
                                .as(
                                        "%s/%s의 requirements %s",
                                        file.getFileName(), vector.get("id").getAsString(), id)
                                .isNotNull();
                    }
                }
            }
        });
    }

    @Test
    void specificationDoesNotUseTheRemovedErrorCodeName() throws IOException {
        assertThat(String.join("\n", Files.readAllLines(SPEC, StandardCharsets.UTF_8)))
                .doesNotContain("OVERLOAD");
    }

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
        for (final String id : allIds()) {
            for (final String word : REMOVED_ID_WORDS) {
                assertThat(id).as(id).doesNotContain(word);
            }
        }
    }
}
