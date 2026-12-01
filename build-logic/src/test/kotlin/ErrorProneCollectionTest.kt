import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ErrorProneCollectionTest {
  @Test
  fun `collected checks stay as warnings`() {
    val rules = ErrorProneCollection.arguments.filter { it.startsWith("-Xep:") }

    assertThat(ErrorProneCollection.arguments).contains("-XepAllErrorsAsWarnings")
    assertThat(rules).isNotEmpty
    assertThat(rules).allSatisfy { rule ->
      assertThat(rule.substringAfterLast(':')).isIn("ERROR", "WARN", "OFF")
    }
    assertThat(rules.filter { it.endsWith(":WARN") }.map { it.split(':')[1] })
      .isSubsetOf(ErrorProneCollection.newWarningRules)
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
