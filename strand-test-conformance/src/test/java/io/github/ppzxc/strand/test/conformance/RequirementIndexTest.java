package io.github.ppzxc.strand.test.conformance;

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

    static final String SECTION_TWO = "## 2. 절";

    @Property(tries = 500)
    void emptyAfterTrimMatchesTheJavaEightStringOperation(@ForAll final String value) {
        final String trimmed = value.trim();
        assertThat(Java8Strings.isEmptyAfterTrim(value))
                .as("matches String.trim() empty semantics")
                .isEqualTo(trimmed.length() == 0);
    }

    static String spec(final String... lines) {
        return String.join("\n", lines);
    }

    static RequirementIndex.Requirement only(final RequirementIndex index, final String requirementId) {
        final RequirementIndex.Requirement found = index.requirement(requirementId);
        assertThat(found).as(requirementId).isNotNull();
        return found;
    }

    static List<String> kinds(final RequirementIndex index) {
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
}
