package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ErrorProneCollectionTest {
  private fun errorPronePolicyLines(): List<String> =
    checkNotNull(javaClass.getResourceAsStream("/errorprone/checks.cfg")) { "Missing Error Prone policy: checks.cfg" }
      .bufferedReader().useLines { lines -> lines.toList() }

  private fun errorProneArguments(): List<String> =
    errorPronePolicyLines().map { it.substringBefore('#').trim() }.filter(String::isNotEmpty)

  private fun validateGlobalDisables(lines: List<String>, today: LocalDate = LocalDate.now()): List<String> {
    val disabled = lines.withIndex().filter { (_, line) ->
      val argument = line.substringBefore('#').trim()
      argument.startsWith("-Xep:") && argument.endsWith(":OFF")
    }.map { (index, line) ->
      val check = line.substringBefore('#').trim().removePrefix("-Xep:").removeSuffix(":OFF")
      val rationale = generateSequence(index - 1) { it - 1 }
        .takeWhile { it >= 0 && lines[it].trimStart().startsWith("#") }
        .map { lines[it].trimStart().removePrefix("#").trim() }
        .toList()
        .asReversed()
        .joinToString(" ")
      check to rationale
    }
    val errors = mutableListOf<String>()
    disabled.forEach { (check, rationale) ->
      val match = METADATA_PATTERN.matchEntire(rationale)
      if (match == null) {
        errors += "$check must have a rationale, approval, and review date"
      } else if (!LocalDate.parse(match.groupValues[2]).isAfter(today)) {
        errors += "$check review date ${match.groupValues[2]} has passed"
      }
    }
    val disabledChecks = disabled.map { it.first }
    errors += disabledChecks.filterNot { it in ALLOWED_GLOBAL_DISABLES }.map { "Unapproved global disable: $it" }
    errors += ALLOWED_GLOBAL_DISABLES.filterNot { it in disabledChecks }.map { "Expected global disable missing: $it" }
    return errors
  }

  @Test
  fun `every global disable has an approved rationale and future review date`() {
    assertThat(validateGlobalDisables(errorPronePolicyLines())).isEmpty()
  }

  @Test
  fun `unapproved or expired global disables fail validation`() {
    val extra = listOf(
      "# Unreviewed check. Approved ppzxc (#566), review by 2099-01-01.",
      "-Xep:MissingBraces:OFF",
      "# Expired check. Approved ppzxc (#566), review by 2020-01-01.",
      "-Xep:EmptyIf:OFF",
    )

    assertThat(validateGlobalDisables(errorPronePolicyLines() + extra))
      .containsExactly(
        "EmptyIf review date 2020-01-01 has passed",
        "Unapproved global disable: MissingBraces",
        "Unapproved global disable: EmptyIf",
      )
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
      .containsExactlyInAnyOrderElementsOf(ALLOWED_GLOBAL_DISABLES.map { "-Xep:$it:OFF" })
  }

  private companion object {
    val ALLOWED_GLOBAL_DISABLES = listOf(
      "UnnecessaryFinal",
      "Var",
      "Varifier",
      "TraditionalJavadocToMarkdown",
      "BooleanParameter",
      "MissingJavadoc",
    )

    val METADATA_PATTERN =
      Regex("""(?<rationale>.+?) Approved ppzxc \(#\d+(?:, #\d+)*\), review by (?<reviewBy>\d{4}-\d{2}-\d{2})\.""")
  }
}
