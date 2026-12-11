package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TermDefinitionLineIsNotNormativeTest {

    @Test
    void termDefinitionLineIsNotNormative() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                "## 1. 절", "- MUST, MUST NOT, SHOULD, SHOULD NOT, MAY는 대문자로 쓴 경우에만 요구 수준을 뜻한다."));

        assertThat(index.problems()).isEmpty();
    }

    @Test
    void headingsFromLevelTwoToFourAttributeAnchorsToTheirSection() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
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
            softly.assertThat(RequirementIndexTest.only(index, "req-in-2").section())
                    .isEqualTo("2");
            softly.assertThat(RequirementIndexTest.only(index, "req-in-21").section())
                    .isEqualTo("2.1");
            softly.assertThat(RequirementIndexTest.only(index, "req-in-213").section())
                    .isEqualTo("2.1.3");
            softly.assertThat(RequirementIndexTest.only(index, "req-in-3").section())
                    .isEqualTo("3");
        });
    }

    @Test
    void mustNotAndShouldNotAreToldApartFromMustAndShould() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO,
                "a(MUST NOT)<a id=\"req-a\"></a>",
                "b(SHOULD NOT)<a id=\"req-b\"></a>",
                "c(SHOULD)<a id=\"req-c\"></a>",
                "d(MUST)<a id=\"req-d\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.only(index, "req-a").keyword())
                    .isEqualTo(RequirementIndex.Keyword.MUST_NOT);
            softly.assertThat(RequirementIndexTest.only(index, "req-b").keyword())
                    .isEqualTo(RequirementIndex.Keyword.SHOULD_NOT);
            softly.assertThat(RequirementIndexTest.only(index, "req-c").keyword())
                    .isEqualTo(RequirementIndex.Keyword.SHOULD);
            softly.assertThat(RequirementIndexTest.only(index, "req-d").keyword())
                    .isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(
                            RequirementIndexTest.only(index, "req-a").keyword().mandatory())
                    .isTrue();
            softly.assertThat(
                            RequirementIndexTest.only(index, "req-b").keyword().mandatory())
                    .isFalse();
        });
    }

    @Test
    void keywordRightNextToHangulIsRecognized() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO,
                "보내야한다(MUST)<a id=\"req-h\"></a>다.",
                "받는다(SHOULD)<a id=\"req-h2\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.only(index, "req-h").keyword())
                    .isEqualTo(RequirementIndex.Keyword.MUST);
            softly.assertThat(RequirementIndexTest.only(index, "req-h2").keyword())
                    .isEqualTo(RequirementIndex.Keyword.SHOULD);
        });
    }

    @Test
    void fencedCodeAndAnchorsBeforeTheFirstHeadingAreHandled() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                "앞말(MUST)<a id=\"req-pre\"></a>",
                RequirementIndexTest.SECTION_TWO,
                "```",
                "MUST (MUST)",
                "```",
                "끝(MUST)<a id=\"req-end\"></a>"));

        assertSoftly(softly -> {
            softly.assertThat(RequirementIndexTest.kinds(index)).containsExactly("ORPHAN_ANCHOR");
            softly.assertThat(index.requirement("req-end")).isNotNull();
            softly.assertThat(index.requirement("req-pre")).isNull();
        });
    }

    @Test
    void unnumberedHeadingEndsTheSection() {
        final RequirementIndex index = RequirementIndex.parse(RequirementIndexTest.spec(
                RequirementIndexTest.SECTION_TWO, "## 부록 A. 매핑", "끝(MUST)<a id=\"req-appendix\"></a>", "다시 말(MUST)"));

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
        final RequirementIndex index = RequirementIndex.parse(
                RequirementIndexTest.spec(RequirementIndexTest.SECTION_TWO, "하나(MUST)<a id=\"Req-foo\"></a>."));

        assertThat(RequirementIndexTest.kinds(index)).containsExactly("INVALID_ANCHOR");
    }
}
