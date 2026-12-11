package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EnumerationTableRowsHaveAnchorsAndInheritTheKeywordTest {

    @Test
    void enumerationTableRowsHaveAnchorsAndInheritTheKeyword() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                "## 5. 절",
                "표의 반응은 모두 다음과 같다(모두 MUST NOT).",
                "",
                "| 순서 | 반응 |",
                "|---|---|",
                "| 1 | 하지 않는다<a id=\"req-row-one\"></a> |",
                "| 2 | 하지 않는다 |"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.only(index, "req-row-one").keyword())
                    .isEqualTo(RequirementIndex.Keyword.MUST_NOT);
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("ANCHORLESS_ITEM");
        });
    }

    @Test
    void keywordParenthesisWithoutAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(
                RequirementIndexTest.spec(RequirementIndexTest.SECTION_TWO, "보낸다(MUST). 앵커가 없다."));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("KEYWORD_NO_ANCHOR");
            softly.assertThat(index.requirements()).isEmpty();
        });
    }

    @Test
    void enumerationItemWithoutAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO,
                "다음은 모두 오류다(모두 MUST).",
                "",
                "- 하나<a id=\"req-one\"></a>",
                "- 둘",
                "- 셋<a id=\"req-three\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("ANCHORLESS_ITEM");
            softly.assertThat(index.problems().get(0).line()).isEqualTo(5);
        });
    }

    @Test
    void enumerationWithoutItemsIsReported() {
        final RequirementIndex index = RequirementIndex.parse(
                RequirementIndexTest.spec(RequirementIndexTest.SECTION_TWO, "다음은 모두 오류다(모두 MUST).", "", "그냥 문단."));

        assertThat(RequirementIndexTest.kinds(index)).containsExactly("EMPTY_ENUMERATION");
    }

    @Test
    void anchorOutsideAnyAllowedPlaceIsAnOrphan() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO,
                "키워드 없는 문장<a id=\"req-orphan\"></a>.",
                "열거 줄(모두 MUST)<a id=\"req-lead\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).contains("ORPHAN_ANCHOR");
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
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO, "표의 반응은 모두 MUST다.", "한글MUST다. 그리고 (MUST)<a id=\"req-ok\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("KEYWORD_OUTSIDE", "KEYWORD_OUTSIDE");
            softly.assertThat(index.requirements()).hasSize(1);
        });
    }

    @Test
    void duplicateAnchorIsReported() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO, "하나(MUST)<a id=\"req-dup\"></a>.", "둘(MUST)<a id=\"req-dup\"></a>."));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("DUPLICATE_ANCHOR");
            softly.assertThat(index.requirements()).hasSize(1);
        });
    }

    @Test
    void anchorIdWithABadShapeIsReported() {
        final RequirementIndex index = RequirementIndex.parse(
                RequirementIndexTest.spec(RequirementIndexTest.SECTION_TWO, "하나(MUST)<a id=\"req-Bad_Name\"></a>."));

        assertThat(RequirementIndexTest.kinds(index)).containsExactly("INVALID_ANCHOR");
    }
}
