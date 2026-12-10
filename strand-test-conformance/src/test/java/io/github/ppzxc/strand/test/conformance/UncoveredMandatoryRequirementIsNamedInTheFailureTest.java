package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class UncoveredMandatoryRequirementIsNamedInTheFailureTest {

    @Test
    void uncoveredMandatoryRequirementIsNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n"
                + "하나(MUST)<a id=\"req-cov\"></a>\n"
                + "둘(MUST NOT)<a id=\"req-excl\"></a>\n"
                + "셋(MUST)<a id=\"req-miss\"></a>\n"
                + "넷(SHOULD)<a id=\"req-soft\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(SpecCoverageTest.VECTOR_A, Arrays.asList("req-cov"));
        final UncoveredRequirements exclusions = UncoveredRequirements.parse(Arrays.asList("req-excl 관측불가 사유"));

        assertThat(SpecCoverageTest.uncoveredMandatory(index, vectors, exclusions))
                .containsExactly("req-miss");
    }

    @Test
    void badExclusionLinesAreNamedInTheFailure() {
        final RequirementIndex index = RequirementIndex.parse("## 2. 절\n"
                + "하나(MUST)<a id=\"req-cov\"></a>\n"
                + "둘(MUST)<a id=\"req-ok\"></a>\n"
                + "셋(SHOULD)<a id=\"req-soft\"></a>\n");
        final SortedMap<String, List<String>> vectors = new TreeMap<>();
        vectors.put(SpecCoverageTest.VECTOR_A, Arrays.asList("req-cov"));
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

        assertThat(SpecCoverageTest.exclusionProblems(index, vectors, exclusions))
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
        assertThat(SpecCoverageTest.index().problems())
                .as("앵커가 없는 키워드 괄호·열거 항목·표 행, 고아·중복 앵커, 괄호 밖 키워드")
                .isEmpty();
    }

    @Test
    void knownRequirementsSitInTheExpectedSections() throws IOException {
        final RequirementIndex index = SpecCoverageTest.index();
        assertSoftly(softly -> {
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-ws-subprotocol-client-offer", "1.2.1", RequirementIndex.Keyword.MUST);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-status-reserved-unknown-recv", "2.5.1", RequirementIndex.Keyword.MUST);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-hello-send-independent-frames", "3.2.2", RequirementIndex.Keyword.MUST);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-close-last-stream-id-equals-highest", "3.5", RequirementIndex.Keyword.MUST);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-ping-ack-no-reply", "3.4", RequirementIndex.Keyword.MUST_NOT);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-ping-idle-send", "3.4.1", RequirementIndex.Keyword.SHOULD);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-check-new-request-order", "5.1", RequirementIndex.Keyword.MUST);
            SpecCoverageTest.assertRequirement(
                    softly, index, "req-security-tls-no-early-data", "6.1", RequirementIndex.Keyword.MUST);
        });
    }

    @Test
    void sendAndRecvAnchorsAreSeparateRequirements() throws IOException {
        final RequirementIndex index = SpecCoverageTest.index();
        assertSoftly(softly -> {
            final List<RequirementIndex.Requirement> sends = index.requirements().stream()
                    .filter(send -> send.id().endsWith("-send"))
                    .filter(send -> index.requirement(receiveId(send)) != null)
                    .collect(Collectors.toList());
            for (final RequirementIndex.Requirement send : sends) {
                final RequirementIndex.Requirement recv = Objects.requireNonNull(index.requirement(receiveId(send)));
                softly.assertThat(recv.section()).as(send.id()).isEqualTo(send.section());
                softly.assertThat(recv.keyword()).as(send.id()).isEqualTo(send.keyword());
            }
            softly.assertThat(sends).as("-send/-recv 쌍").isNotEmpty();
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

    private static String receiveId(final RequirementIndex.Requirement send) {
        return send.id().substring(0, send.id().length() - "-send".length()) + "-recv";
    }

    @Test
    void section51DefinesOnlyTheCheckOrderAndReactions() throws IOException {
        final RequirementIndex index = SpecCoverageTest.index();
        assertSoftly(softly -> {
            final long inSection = index.requirements().stream()
                    .filter(requirement -> Objects.equals(requirement.section(), "5.1"))
                    .count();
            for (final RequirementIndex.Requirement requirement : index.requirements()) {
                final boolean inTable = Objects.equals(requirement.section(), "5.1");
                final boolean checkId = requirement.id().startsWith("req-check-");
                softly.assertThat(inTable)
                        .as("%s: 5.1절의 앵커는 req-check-이고, req-check-는 5.1절에만 있다", requirement.id())
                        .isEqualTo(checkId);
            }
            softly.assertThat(inSection)
                    .as("5.1절 표의 검사 순서·반응 앵커(행 1~6, 행 5는 반응 3개와 순서)")
                    .isEqualTo(11L);
        });
    }

    @Test
    void vectorsPointOnlyToExistingMandatoryRequirements() throws IOException {
        final RequirementIndex index = SpecCoverageTest.index();
        final Map<String, List<String>> byVector = RawVectors.requirementsByKey();
        assertSoftly(softly -> {
            softly.assertThat(SpecCoverageTest.unknownReferences(index, byVector))
                    .isEmpty();
            softly.assertThat(SpecCoverageTest.nonMandatoryReferences(index, byVector))
                    .isEmpty();
        });
    }
}
