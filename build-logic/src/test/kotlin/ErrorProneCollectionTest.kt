import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ErrorProneCollectionTest {
  @Test
  fun `collected checks are errors`() {
    val rules = ErrorProneCollection.arguments.filter { it.startsWith("-Xep:") }

    assertThat(ErrorProneCollection.arguments).doesNotContain("-XepAllErrorsAsWarnings")
    assertThat(rules).isNotEmpty
    assertThat(rules).allSatisfy { rule ->
      assertThat(rule.substringAfterLast(':')).isIn("ERROR", "OFF")
    }
    assertThat(rules.filter { it.endsWith(":OFF") })
      .containsExactlyInAnyOrder(
        "-Xep:UnnecessaryFinal:OFF",
        "-Xep:Var:OFF",
        "-Xep:Varifier:OFF",
        "-Xep:TraditionalJavadocToMarkdown:OFF",
        "-Xep:BooleanParameter:OFF",
      )
  }
}
