package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ErrorProneCollectionTest {
  private fun errorProneArguments(): List<String> =
    checkNotNull(javaClass.getResourceAsStream("/errorprone/checks.cfg")) { "Missing Error Prone policy: checks.cfg" }
      .bufferedReader().useLines { lines ->
        lines.map { it.substringBefore('#').trim() }.filter(String::isNotEmpty).toList()
      }

  @Test
  fun `collected checks fail the build`() {
    val arguments = errorProneArguments()
    val rules = arguments.filter { it.startsWith("-Xep:") }

    assertThat(arguments)
      .doesNotContain("-XepAllErrorsAsWarnings", "-XepAllDisabledChecksAsWarnings", "-XepAllSuggestionsAsWarnings")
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
        "-Xep:MissingJavadoc:OFF",
      )
  }
}
