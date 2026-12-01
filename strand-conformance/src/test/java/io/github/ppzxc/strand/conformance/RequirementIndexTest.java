package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class RequirementIndexTest {

    private static final String SECTION_TWO = "## 2. 절";

    @Property(tries = 500)
    void emptyAfterTrimMatchesTheJavaEightStringOperation(@ForAll final String value) {
        final String trimmed = value.trim();
        assertThat(Java8Strings.isEmptyAfterTrim(value))
                .as("matches String.trim() empty semantics")
                .isEqualTo(trimmed.length() == 0);
    }

    private static String spec(final String... lines) {
        return String.join("\n", lines);
    }

    private static RequirementIndex.Requirement only(final RequirementIndex index, final String requirementId) {
        final RequirementIndex.Requirement found = index.requirement(requirementId);
        assertThat(found).as(requirementId).isNotNull();
        return found;
    }

    private static List<String> kinds(final RequirementIndex index) {
        final List<String> kinds = new ArrayList<>();
        for (final RequirementIndex.Problem problem : index.problems()) {
            kinds.add(problem.kind().name());
        }
        return kinds;
    }

    @Test
    void repositoryRootRejectsASpecificationPathWithoutAParent() {
        assertThatThrownBy(() -> RequirementIndex.repositoryRoot(Paths.get(System.getProperty("file.separator"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("docs/specification/")
                .hasMessageContaining(
                        Paths.get(System.getProperty("file.separator")).toString());
    }

    @Test
    void anchorAfterKeywordParenthesisInALine() {
        final RequirementIndex index = RequirementIndex.parse(
                spec("## 2. 제목", "", "### 2.1 절", "", "보낸다(MUST)<a id=\"req-a-b\"></a>. 그 밖의 말.", ""));

        final RequirementIndex.Requirement requirement = only(index, "req-a-b");
        assertSoftly(softly -> {
            softly.assertThat(requirement.section()).isEqualTo("2.1");
            softly.assertThat(requirement.keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(index.problems()).isEmpty();
        });
    }

    @Test
    void keywordParenthesisMayCarryASectionReference() {
        final RequirementIndex index =
                RequirementIndex.parse(spec("## 5. 절", "연결 오류다(MUST, 5.1절)<a id=\"req-x\"></a>."));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-x").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(index.problems()).isEmpty();
        });
    }

    @Test
    void anchorsInATableCellAfterTheKeywordParenthesis() {
        final RequirementIndex index = RequirementIndex.parse(
                spec("## 3. 절", "", "| 조건 | 반응 |", "|---|---|", "| 하나 | 닫는다(MUST)<a id=\"req-cell-close\"></a> |"));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-cell-close").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(index.problems()).isEmpty();
        });
    }

    @Test
    void sendAndRecvAnchorsSideBySideGiveOneRequirementPerSide() {
        final RequirementIndex index = RequirementIndex.parse(
                spec("## 3. 절", "0으로 보내고 받으면 무시한다(MUST)<a id=\"req-z-send\"></a><a id=\"req-z-recv\"></a>."));

        assertSoftly(softly -> {
            softly.assertThat(index.requirements())
                    .extracting(RequirementIndex.Requirement::id)
                    .containsExactly("req-z-send", "req-z-recv");
            softly.assertThat(index.problems()).isEmpty();
        });
    }

    @Test
    void enumerationItemsInheritTheLeadKeywordUnlessTheyHaveTheirOwn() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                "## 3. 절",
                "",
                "송신 규칙은 다음과 같다(모두 MUST).",
                "",
                "1. 첫째<a id=\"req-first\"></a>",
                "2. 둘째 하위는 지켜도 되고(SHOULD)<a id=\"req-second-should\"></a> 나머지는 본다.<a id=\"req-second\"></a>",
                "   - 이어지는 줄 <a id=\"req-nested\"></a>",
                "",
                "문단이 끝난다."));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-first").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(only(index, "req-second").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(only(index, "req-nested").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(only(index, "req-second-should").keyword()).isEqualTo(RequirementIndex.Keyword.SHOULD);
            softly.assertThat(index.problems()).isEmpty();
        });
    }

    @Test
    void enumerationTableRowsHaveAnchorsAndInheritTheKeyword() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                "## 5. 절",
                "표의 반응은 모두 다음과 같다(모두 MUST NOT).",
                "",
                "| 순서 | 반응 |",
                "|---|---|",
                "| 1 | 하지 않는다<a id=\"req-row-one\"></a> |",
                "| 2 | 하지 않는다 |"));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-row-one").keyword()).isEqualTo(RequirementIndex.Keyword.MUST_NOT);
            softly.assertThat(kinds(index)).containsExactly("ANCHORLESS_ITEM");
        });
    }

    @Test
    void keywordParenthesisWithoutAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(spec(SECTION_TWO, "보낸다(MUST). 앵커가 없다."));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).containsExactly("KEYWORD_NO_ANCHOR");
            softly.assertThat(index.requirements()).isEmpty();
        });
    }

    @Test
    void enumerationItemWithoutAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                SECTION_TWO,
                "다음은 모두 오류다(모두 MUST).",
                "",
                "- 하나<a id=\"req-one\"></a>",
                "- 둘",
                "- 셋<a id=\"req-three\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).containsExactly("ANCHORLESS_ITEM");
            softly.assertThat(index.problems().get(0).line()).isEqualTo(5);
        });
    }

    @Test
    void enumerationWithoutItemsIsReported() {
        final RequirementIndex index = RequirementIndex.parse(spec(SECTION_TWO, "다음은 모두 오류다(모두 MUST).", "", "그냥 문단."));

        assertThat(kinds(index)).containsExactly("EMPTY_ENUMERATION");
    }

    @Test
    void anchorOutsideAnyAllowedPlaceIsAnOrphan() {
        final RequirementIndex index = RequirementIndex.parse(
                spec(SECTION_TWO, "키워드 없는 문장<a id=\"req-orphan\"></a>.", "열거 줄(모두 MUST)<a id=\"req-lead\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).contains("ORPHAN_ANCHOR");
            softly.assertThat(index.problems())
                    .extracting(RequirementIndex.Problem::detail)
                    .anyMatch(d -> d.contains("req-orphan"));
            softly.assertThat(index.problems())
                    .extracting(RequirementIndex.Problem::detail)
                    .anyMatch(d -> d.contains("req-lead"));
        });
    }

    @Test
    void keywordOutsideParenthesisIsReported() {
        final RequirementIndex index = RequirementIndex.parse(
                spec(SECTION_TWO, "표의 반응은 모두 MUST다.", "한글MUST다. 그리고 (MUST)<a id=\"req-ok\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).containsExactly("KEYWORD_OUTSIDE", "KEYWORD_OUTSIDE");
            softly.assertThat(index.requirements()).hasSize(1);
        });
    }

    @Test
    void duplicateAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(
                spec(SECTION_TWO, "하나(MUST)<a id=\"req-dup\"></a>.", "둘(MUST)<a id=\"req-dup\"></a>."));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).containsExactly("DUPLICATE_ANCHOR");
            softly.assertThat(index.requirements()).hasSize(1);
        });
    }

    @Test
    void anchorIdWithABadShapeIsReported() {
        final RequirementIndex index =
                RequirementIndex.parse(spec(SECTION_TWO, "하나(MUST)<a id=\"req-Bad_Name\"></a>."));

        assertThat(kinds(index)).containsExactly("INVALID_ANCHOR");
    }

    @Test
    void termDefinitionLineIsNotNormative() {
        final RequirementIndex index = RequirementIndex.parse(
                spec("## 1. 절", "- MUST, MUST NOT, SHOULD, SHOULD NOT, MAY는 대문자로 쓴 경우에만 요구 수준을 뜻한다."));

        assertThat(index.problems()).isEmpty();
    }

    @Test
    void headingsFromLevelTwoToFourAttributeAnchorsToTheirSection() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                "# 문서",
                "## 2. 가",
                "가(MUST)<a id=\"req-in-2\"></a>",
                "### 2.1 나",
                "나(MUST)<a id=\"req-in-21\"></a>",
                "#### 2.1.3. 다",
                "다(MUST)<a id=\"req-in-213\"></a>",
                "## 3 라",
                "라(MUST)<a id=\"req-in-3\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-in-2").section()).isEqualTo("2");
            softly.assertThat(only(index, "req-in-21").section()).isEqualTo("2.1");
            softly.assertThat(only(index, "req-in-213").section()).isEqualTo("2.1.3");
            softly.assertThat(only(index, "req-in-3").section()).isEqualTo("3");
        });
    }

    @Test
    void mustNotAndShouldNotAreToldApartFromMustAndShould() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                SECTION_TWO,
                "a(MUST NOT)<a id=\"req-a\"></a>",
                "b(SHOULD NOT)<a id=\"req-b\"></a>",
                "c(SHOULD)<a id=\"req-c\"></a>",
                "d(MUST)<a id=\"req-d\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-a").keyword()).isEqualTo(RequirementIndex.Keyword.MUST_NOT);
            softly.assertThat(only(index, "req-b").keyword()).isEqualTo(RequirementIndex.Keyword.SHOULD_NOT);
            softly.assertThat(only(index, "req-c").keyword()).isEqualTo(RequirementIndex.Keyword.SHOULD);
            softly.assertThat(only(index, "req-d").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(only(index, "req-a").keyword().mandatory()).isTrue();
            softly.assertThat(only(index, "req-b").keyword().mandatory()).isFalse();
        });
    }

    @Test
    void keywordRightNextToHangulIsRecognized() {
        final RequirementIndex index = RequirementIndex.parse(
                spec(SECTION_TWO, "보내야한다(MUST)<a id=\"req-h\"></a>다.", "받는다(SHOULD)<a id=\"req-h2\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(only(index, "req-h").keyword()).isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(only(index, "req-h2").keyword()).isEqualTo(RequirementIndex.Keyword.SHOULD);
        });
    }

    @Test
    void fencedCodeAndAnchorsBeforeTheFirstHeadingAreHandled() {
        final RequirementIndex index = RequirementIndex.parse(spec(
                "앞말(MUST)<a id=\"req-pre\"></a>",
                SECTION_TWO,
                "```",
                "MUST (MUST)",
                "```",
                "끝(MUST)<a id=\"req-end\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(kinds(index)).containsExactly("ORPHAN_ANCHOR");
            softly.assertThat(index.requirement("req-end")).isNotNull();
            softly.assertThat(index.requirement("req-pre")).isNull();
        });
    }

    @Test
    void unnumberedHeadingEndsTheSection() {
        final RequirementIndex index = RequirementIndex.parse(
                spec(SECTION_TWO, "## 부록 A. 매핑", "끝(MUST)<a id=\"req-appendix\"></a>", "다시 말(MUST)"));

        assertThat(index.requirement("req-appendix")).isNull();
    }

    @Test
    void deeperUnnumberedHeadingsKeepTheSectionAndCrlfIsAccepted() {
        final RequirementIndex index = RequirementIndex.parse(
                "## 5. 절\r\n##### 비고\r\n다음은 모두 오류다(모두 MUST).\r\n\r\n- 하나<a id=\"req-one\"></a>\r\n");

        assertSoftly(softly -> {
            softly.assertThat(index.problems()).isEmpty();
            softly.assertThat(index.requirement("req-one").section()).isEqualTo("5");
        });
    }

    @Test
    void uppercasePrefixAnchorIsAnInvalidAnchorNotAMissingOne() {
        final RequirementIndex index = RequirementIndex.parse(spec(SECTION_TWO, "하나(MUST)<a id=\"Req-foo\"></a>."));

        assertThat(kinds(index)).containsExactly("INVALID_ANCHOR");
    }
}
