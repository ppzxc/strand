package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ErrorProneCollectionTest {
  private fun errorPronePolicyLines(): List<String> =
    checkNotNull(javaClass.getResourceAsStream("/errorprone/checks.cfg")) { "Missing Error Prone policy: checks.cfg" }
      .bufferedReader().useLines { lines -> lines.toList() }

  private fun errorProneArguments(): List<String> =
    errorPronePolicyLines().map { it.substringBefore('#').trim() }.filter(String::isNotEmpty)

  @Test
  fun `every global disable has an approved rationale and review date`() {
    val lines = errorPronePolicyLines()
    val disabled = lines.withIndex().filter { (_, line) ->
      val argument = line.substringBefore('#').trim()
      argument.startsWith("-Xep:") && argument.endsWith(":OFF")
    }

    assertThat(disabled).hasSize(6)
    disabled.forEach { (index, line) ->
      val check = line.substringBefore('#').trim().removePrefix("-Xep:").removeSuffix(":OFF")
      val comments = generateSequence(index - 1) { it - 1 }
        .takeWhile { it >= 0 && lines[it].trimStart().startsWith("#") }
        .map { lines[it].trimStart().removePrefix("#").trim() }
        .toList()
        .asReversed()
      val rationale = comments.joinToString(" ")
      assertThat(rationale)
        .describedAs("$check must have a rationale before its approval")
        .containsPattern(Regex("""\S.+Approved ppzxc \(#\d+(?:, #\d+)*\), review by \d{4}-\d{2}-\d{2}\.""").toPattern())
    }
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
