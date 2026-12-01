package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SpecCoverageTest {

    private static final String VECTOR_A = "f.json/a";

    private static List<String> uncoveredMandatory(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions) {
        final Set<String> referenced = RawVectors.referencedIn(byVector);
        final List<String> result = new ArrayList<>();
        for (final RequirementIndex.Requirement requirement : index.requirements()) {
            if (requirement.keyword().mandatory()
                    && !referenced.contains(requirement.id())
                    && !exclusions.ids().contains(requirement.id())) {
                result.add(requirement.id());
            }
        }
        return result;
    }

    private static List<String> exclusionProblems(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions) {
        final List<String> problems = new ArrayList<>(exclusions.problems());
        final Set<String> referenced = RawVectors.referencedIn(byVector);
        for (final String id : exclusions.ids()) {
            final RequirementIndex.Requirement requirement = index.requirement(id);
            if (requirement == null) {
                problems.add("제외 목록의 식별자가 규격에 없다: " + id);
            } else if (!requirement.keyword().mandatory()) {
                problems.add("제외 목록에 " + requirement.keyword() + " 요구사항이 있다: " + id);
            }
            if (referenced.contains(id)) {
                problems.add("제외 목록의 식별자를 벡터가 가리킨다. 줄을 지운다: " + id);
            }
        }
        return problems;
    }

    @Test
    void everyMandatoryRequirementIsCoveredByAVectorOrExcluded() throws IOException {
        assertThat(uncoveredMandatory(index(), RawVectors.requirementsByKey(), UncoveredRequirements.load()))
                .as("벡터가 가리키지 않는 MUST·MUST NOT 요구사항. 벡터를 추가하거나 uncovered-requirements.txt에 범주와 사유를 붙여 올린다")
                .isEmpty();
    }

    @Test
    void exclusionsAreWellFormedMandatoryRequirementsNoVectorCovers() throws IOException {
        assertThat(exclusionProblems(index(), RawVectors.requirementsByKey(), UncoveredRequirements.load()))
                .isEmpty();
    }

    @Test
    void uncoveredMandatoryRequirementIsNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n"
                + "하나(MUST)<a id=\"req-cov\"></a>\n"
                + "둘(MUST NOT)<a id=\"req-excl\"></a>\n"
                + "셋(MUST)<a id=\"req-miss\"></a>\n"
                + "넷(SHOULD)<a id=\"req-soft\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(VECTOR_A, Arrays.asList("req-cov"));
        final UncoveredRequirements exclusions = UncoveredRequirements.parse(Arrays.asList("req-excl 관측불가 사유"));

        assertThat(uncoveredMandatory(index, vectors, exclusions)).containsExactly("req-miss");
    }

    @Test
    void badExclusionLinesAreNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n"
                + "하나(MUST)<a id=\"req-cov\"></a>\n"
                + "둘(MUST)<a id=\"req-ok\"></a>\n"
                + "셋(SHOULD)<a id=\"req-soft\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(VECTOR_A, Arrays.asList("req-cov"));
        final UncoveredRequirements exclusions = UncoveredRequirements.parse(Arrays.asList(
                "# 주석",
                "",
                "req-ok 관측불가 정상",
                "req-nocategory 사유만 있고 범주 표지가 없다",
                "req-missing-reason 형식미지원",
                "req-ghost 관측불가 규격에 없다",
                "req-soft 관측불가 SHOULD다",
                "req-cov 형식미지원 벡터가 가리킨다",
                "req-ok 관측불가 두 번 올랐다"));

        assertThat(exclusionProblems(index, vectors, exclusions))
                .hasSize(6)
                .anyMatch(p -> p.contains("req-nocategory") && p.contains("범주"))
                .anyMatch(p -> p.contains("req-missing-reason"))
                .anyMatch(p -> p.contains("req-ghost") && p.contains("규격에 없다"))
                .anyMatch(p -> p.contains("req-soft") && p.contains("SHOULD"))
                .anyMatch(p -> p.contains("req-cov") && p.contains("벡터가 가리킨다"))
                .anyMatch(p -> p.contains("req-ok") && p.contains("두 번"));
    }

    @Test
    void exclusionsUseOnlyTheTwoCategories() throws IOException {
        final UncoveredRequirements exclusions = UncoveredRequirements.load();
        assertSoftly(softly -> {
            for (final String id : exclusions.ids()) {
                softly.assertThat(exclusions.category(id)).as(id).isIn(UncoveredRequirements.CATEGORIES);
                softly.assertThat(exclusions.reason(id)).as(id).isNotBlank();
            }
        });
    }

    @Test
    void specHasNoAnchorProblems() throws IOException {
        assertThat(index().problems())
                .as("앵커가 없는 키워드 괄호·열거 항목·표 행, 고아·중복 앵커, 괄호 밖 키워드")
                .isEmpty();
    }

    @Test
    void knownRequirementsSitInTheExpectedSections() throws IOException {
        final RequirementIndex index = index();
        assertSoftly(softly -> {
            assertRequirement(softly, index, "req-ws-subprotocol-client-offer", "1.2.1", RequirementIndex.Keyword.MUST);
            assertRequirement(
                    softly, index, "req-status-reserved-unknown-recv", "2.5.1", RequirementIndex.Keyword.MUST);
            assertRequirement(
                    softly, index, "req-hello-send-independent-frames", "3.2.2", RequirementIndex.Keyword.MUST);
            assertRequirement(
                    softly, index, "req-close-last-stream-id-equals-highest", "3.5", RequirementIndex.Keyword.MUST);
            assertRequirement(softly, index, "req-ping-ack-no-reply", "3.4", RequirementIndex.Keyword.MUST_NOT);
            assertRequirement(softly, index, "req-ping-idle-send", "3.4.1", RequirementIndex.Keyword.SHOULD);
            assertRequirement(softly, index, "req-check-new-request-order", "5.1", RequirementIndex.Keyword.MUST);
            assertRequirement(softly, index, "req-security-tls-no-early-data", "6.1", RequirementIndex.Keyword.MUST);
        });
    }

    @Test
    void sendAndRecvAnchorsAreSeparateRequirements() throws IOException {
        final RequirementIndex index = index();
        assertSoftly(softly -> {
            int pairs = 0;
            for (final RequirementIndex.Requirement send : index.requirements()) {
                if (!send.id().endsWith("-send")) {
                    continue;
                }
                final String stem = send.id().substring(0, send.id().length() - "-send".length());
                final RequirementIndex.Requirement recv = index.requirement(stem + "-recv");
                if (recv != null) {
                    pairs++;
                    softly.assertThat(recv.section()).as(stem).isEqualTo(send.section());
                    softly.assertThat(recv.keyword()).as(stem).isEqualTo(send.keyword());
                }
            }
            softly.assertThat(pairs).as("-send/-recv 쌍").isPositive();
            softly.assertThat(index.requirement("req-frame-reserved-zero-send")).isNotNull();
            softly.assertThat(index.requirement("req-frame-reserved-ignore-recv"))
                    .isNotNull();
            softly.assertThat(index.requirement("req-frame-reserved-zero-send").section())
                    .isEqualTo("2.2.7");
            softly.assertThat(
                            index.requirement("req-frame-reserved-ignore-recv").section())
                    .isEqualTo("2.2.7");
        });
    }

    @Test
    void section51DefinesOnlyTheCheckOrderAndReactions() throws IOException {
        final RequirementIndex index = index();
        assertSoftly(softly -> {
            int inSection = 0;
            for (final RequirementIndex.Requirement requirement : index.requirements()) {
                final boolean inTable = Objects.equals(requirement.section(), "5.1");
                final boolean checkId = requirement.id().startsWith("req-check-");
                softly.assertThat(inTable)
                        .as("%s: 5.1절의 앵커는 req-check-이고, req-check-는 5.1절에만 있다", requirement.id())
                        .isEqualTo(checkId);
                if (inTable) {
                    inSection++;
                }
            }
            softly.assertThat(inSection)
                    .as("5.1절 표의 검사 순서·반응 앵커(행 1~6, 행 5는 반응 3개와 순서)")
                    .isEqualTo(11);
        });
    }

    private static void assertRequirement(
            final SoftAssertions softly,
            final RequirementIndex index,
            final String requirementId,
            final String section,
            final RequirementIndex.Keyword keyword) {
        final RequirementIndex.Requirement requirement = index.requirement(requirementId);
        softly.assertThat(requirement).as(requirementId).isNotNull();
        softly.assertThat(requirement.section()).as(requirementId + " 절").isEqualTo(section);
        softly.assertThat(requirement.keyword()).as(requirementId + " 키워드").isEqualTo(keyword);
    }

    private static RequirementIndex index() {
        return RequirementIndex.ofSpecification();
    }

    private static List<String> deletedRequirementIds() throws IOException {
        return UncoveredRequirements.dataLines("/deleted-requirement-ids.txt");
    }

    private static List<String> unknownReferences(
            final RequirementIndex index, final Map<String, List<String>> byVector) {
        final List<String> problems = new ArrayList<>();
        for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
            for (final String id : vector.getValue()) {
                if (index.requirement(id) == null) {
                    problems.add(vector.getKey() + "의 requirements가 규격에 없는 식별자를 가리킨다: " + id);
                }
            }
        }
        return problems;
    }

    private static List<String> nonMandatoryReferences(
            final RequirementIndex index, final Map<String, List<String>> byVector) {
        final List<String> problems = new ArrayList<>();
        for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
            for (final String id : vector.getValue()) {
                final RequirementIndex.Requirement requirement = index.requirement(id);
                if (requirement != null && !requirement.keyword().mandatory()) {
                    problems.add(vector.getKey() + "의 requirements가 " + requirement.keyword() + " 요구사항을 가리킨다: " + id);
                }
            }
        }
        return problems;
    }

    private static List<String> revivedDeletedIds(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions,
            final List<String> deleted) {
        final List<String> problems = new ArrayList<>();
        for (final String id : deleted) {
            if (index.requirement(id) != null) {
                problems.add("지운 식별자가 규격 앵커로 다시 나온다: " + id);
            }
            for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
                if (vector.getValue().contains(id)) {
                    problems.add("지운 식별자를 " + vector.getKey() + "의 requirements가 가리킨다: " + id);
                }
            }
            if (exclusions.ids().contains(id)) {
                problems.add("지운 식별자가 제외 목록에 나온다: " + id);
            }
        }
        return problems;
    }

    @Test
    void vectorsPointOnlyToExistingMandatoryRequirements() throws IOException {
        final RequirementIndex index = index();
        final Map<String, List<String>> byVector = RawVectors.requirementsByKey();
        assertSoftly(softly -> {
            softly.assertThat(unknownReferences(index, byVector)).isEmpty();
            softly.assertThat(nonMandatoryReferences(index, byVector)).isEmpty();
        });
    }

    @Test
    void deletedRequirementIdsDoNotReturn() throws IOException {
        final List<String> deleted = deletedRequirementIds();
        final RequirementIndex index = index();
        final Map<String, List<String>> byVector = RawVectors.requirementsByKey();
        final UncoveredRequirements exclusions = UncoveredRequirements.load();
        assertSoftly(softly -> {
            softly.assertThat(deleted)
                    .allMatch(id -> Check.REQUIREMENT_ID.matcher(id).matches());
            softly.assertThat(revivedDeletedIds(index, byVector, exclusions, deleted))
                    .isEmpty();
        });
    }

    @Test
    void unknownIdentifierIsNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n보낸다(MUST)<a id=\"req-known\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put("f.json/ok", Arrays.asList("req-known"));
        vectors.put("f.json/typo", Arrays.asList("req-knwon"));

        assertThat(unknownReferences(index, vectors))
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
        vectors.put(VECTOR_A, Arrays.asList("req-m", "req-mn", "req-s"));
        vectors.put("f.json/b", Arrays.asList("req-sn"));

        assertThat(nonMandatoryReferences(index, vectors))
                .hasSize(2)
                .anyMatch(p -> p.contains(VECTOR_A) && p.contains("req-s"))
                .anyMatch(p -> p.contains("f.json/b") && p.contains("req-sn"));
    }

    @Test
    void deletedNameInASpecAnchorVectorOrExclusionFails() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n보낸다(MUST)<a id=\"req-old\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(VECTOR_A, Arrays.asList("req-gone"));

        assertThat(revivedDeletedIds(
                        index,
                        vectors,
                        UncoveredRequirements.parse(Arrays.asList("req-listed 형식미지원 사유")),
                        Arrays.asList("req-old", "req-gone", "req-never", "req-listed")))
                .hasSize(3)
                .anyMatch(p -> p.contains("req-listed") && p.contains("제외 목록"))
                .anyMatch(p -> p.contains("req-old"))
                .anyMatch(p -> p.contains("req-gone") && p.contains(VECTOR_A));
    }
}
