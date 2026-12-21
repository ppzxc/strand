package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class SuppressionBaselineScriptTest {
  @TempDir
  lateinit var root: File

  private val script = File("../config/policy/verify-suppressions.py").absoluteFile

  @Test
  fun `rejects SpotBugs filter matches`() {
    Files.createDirectories(File(root, "config/spotbugs").toPath())
    File(root, "config/spotbugs/exclude-filter.xml").writeText(
      """<?xml version="1.0" encoding="UTF-8"?>
        |<FindBugsFilter>
        |  <Match>
        |    <Class name="p.Sample"/>
        |    <Bug pattern="EI_EXPOSE_REP"/>
        |  </Match>
        |</FindBugsFilter>
        |""".trimMargin(),
    )
    val baseline = File(root, "suppressions.baseline").apply { writeText("") }

    val result = run(baseline)

    assertThat(result.exitCode).isEqualTo(2)
    assertThat(result.output).contains("exclude-filter.xml must stay empty")
  }

  @Test
  fun `rejects SpotBugs filter root bug children`() {
    Files.createDirectories(File(root, "config/spotbugs").toPath())
    File(root, "config/spotbugs/exclude-filter.xml").writeText(
      """<?xml version="1.0" encoding="UTF-8"?>
        |<FindBugsFilter>
        |  <Bug pattern="EI_EXPOSE_REP"/>
        |</FindBugsFilter>
        |""".trimMargin(),
    )
    val baseline = File(root, "suppressions.baseline").apply { writeText("") }

    val result = run(baseline)

    assertThat(result.exitCode).isEqualTo(2)
    assertThat(result.output).contains("exclude-filter.xml must stay empty")
  }

  @Test
  fun `rejects namespaced SpotBugs filter matches`() {
    Files.createDirectories(File(root, "config/spotbugs").toPath())
    File(root, "config/spotbugs/exclude-filter.xml").writeText(
      """<?xml version="1.0" encoding="UTF-8"?>
        |<FindBugsFilter xmlns="urn:spotbugs">
        |  <Match>
        |    <Bug pattern="EI_EXPOSE_REP"/>
        |  </Match>
        |</FindBugsFilter>
        |""".trimMargin(),
    )
    val baseline = File(root, "suppressions.baseline").apply { writeText("") }

    val result = run(baseline)

    assertThat(result.exitCode).isEqualTo(2)
    assertThat(result.output).contains("exclude-filter.xml must stay empty")
  }

  @Test
  fun `accepts an empty SpotBugs filter`() {
    Files.createDirectories(File(root, "config/spotbugs").toPath())
    File(root, "config/spotbugs/exclude-filter.xml").writeText(
      """<?xml version="1.0" encoding="UTF-8"?>
        |<FindBugsFilter/>
        |""".trimMargin(),
    )
    val baseline = File(root, "suppressions.baseline").apply { writeText("") }

    val result = run(baseline)

    assertThat(result.exitCode).isEqualTo(0)
    assertThat(result.output).contains("Suppression baseline OK (0 suppressions)")
  }

  private fun run(baseline: File): Result {
    val process = ProcessBuilder(
      "python3",
      script.absolutePath,
      "--root",
      root.absolutePath,
      "--baseline",
      baseline.absolutePath,
    )
      .directory(root)
      .redirectErrorStream(true)
      .start()
    val output = process.inputStream.bufferedReader().readText()
    return Result(process.waitFor(), output)
  }

  private data class Result(val exitCode: Int, val output: String)
}
