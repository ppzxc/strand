package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class DeletedRequirementIdsDoNotReturnTest {

    @Test
    void deletedRequirementIdsDoNotReturn() throws IOException {
        final List<String> deleted = SpecCoverageTest.deletedRequirementIds();
        final RequirementIndex index = SpecCoverageTest.index();
        final Map<String, List<String>> byVector = RawVectors.requirementsByKey();
        final UncoveredRequirements exclusions = UncoveredRequirements.load();
        assertSoftly(softly -> {
            softly.assertThat(deleted)
                    .allMatch(id -> Check.REQUIREMENT_ID.matcher(id).matches());
            softly.assertThat(SpecCoverageTest.revivedDeletedIds(index, byVector, exclusions, deleted))
                    .isEmpty();
        });
    }

    @Test
    void unknownIdentifierIsNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n보낸다(MUST)<a id=\"req-known\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put("f.json/ok", Arrays.asList("req-known"));
        vectors.put("f.json/typo", Arrays.asList("req-knwon"));

        assertThat(SpecCoverageTest.unknownReferences(index, vectors))
                .hasSize(1)
                .allMatch(p -> p.contains("f.json/typo") && p.contains("req-knwon"));
    }

    @Test
    void shouldRequirementsCannotBeReferenced() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n"
                + "하나(MUST)<a id=\"req-m\"></a>\n"
                + "둘(MUST NOT)<a id=\"req-mn\"></a>\n"
                + "셋(SHOULD)<a id=\"req-s\"></a>\n"
                + "넷(SHOULD NOT)<a id=\"req-sn\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(SpecCoverageTest.VECTOR_A, Arrays.asList("req-m", "req-mn", "req-s"));
        vectors.put("f.json/b", Arrays.asList("req-sn"));

        assertThat(SpecCoverageTest.nonMandatoryReferences(index, vectors))
                .hasSize(2)
                .anyMatch(p -> p.contains(SpecCoverageTest.VECTOR_A) && p.contains("req-s"))
                .anyMatch(p -> p.contains("f.json/b") && p.contains("req-sn"));
    }

    @Test
    void deletedNameInASpecAnchorVectorOrExclusionFails() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n보낸다(MUST)<a id=\"req-old\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(SpecCoverageTest.VECTOR_A, Arrays.asList("req-gone"));

        assertThat(SpecCoverageTest.revivedDeletedIds(
                        index,
                        vectors,
                        UncoveredRequirements.parse(Arrays.asList("req-listed 형식미지원 사유")),
                        Arrays.asList("req-old", "req-gone", "req-never", "req-listed")))
                .hasSize(3)
                .anyMatch(p -> p.contains("req-listed") && p.contains("제외 목록"))
                .anyMatch(p -> p.contains("req-old"))
                .anyMatch(p -> p.contains("req-gone") && p.contains(SpecCoverageTest.VECTOR_A));
    }
}
