package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Test-runtime dependency and jqwik-engine requirements for Java modules. */
class TestDependencyPolicyTest {
  @TempDir
  lateinit var dir: File

  private fun fixture(extra: String = ""): BuildFixture =
    BuildFixture(dir, "strand.java-conventions", usesCompatExtension = false).also {
      it.buildScript("0.0.1", extra)
    }

  @Test
  fun `test verification requires the jqwik engine`() {
    val f = fixture()

    val result = f.run("verifyTestDependencies")

    assertThat(result.task(":verifyTestDependencies")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).contains("jqwik engine")
  }

  @Test
  fun `resolved Instancio test dependency fails verification`() {
    val f = fixture("dependencies { testImplementation(\"org.instancio:instancio-core:5.5.0\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("Instancio").contains("org.instancio:instancio-core")
  }

  @Test
  fun `test verification fails when the jqwik engine is excluded`() {
    val f = fixture("configurations.named(\"testRuntimeClasspath\") { exclude(group = \"net.jqwik\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("jqwik engine")
  }

  @Test
  fun `jqwik on a production classpath fails verification`() {
    val f = fixture("dependencies { implementation(\"net.jqwik:jqwik:1.10.2\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("jqwik must remain test-only")
  }

  @Test
  fun `jqwik failure report replays the same shrunk sample from its seed`() {
    val f = fixture()
    f.write(
      "src/test/java/example/ReplayablePropertyTest.java",
      """
      package example;

      import static org.junit.jupiter.api.Assertions.assertTrue;
      import net.jqwik.api.ForAll;
      import net.jqwik.api.Property;
      import net.jqwik.api.constraints.IntRange;

      class ReplayablePropertyTest {
        @Property(tries = 200, seed = "424242", edgeCases = net.jqwik.api.EdgeCasesMode.NONE)
        void alwaysReportsItsMinimalCounterexample(@ForAll @IntRange(min = 1, max = 1000) final int value) {
          assertTrue(value <= 99);
        }
      }
      """.trimIndent() + "\n",
    )

    f.fail("test", "--tests", "example.ReplayablePropertyTest")
    val firstReport = File(f.dir, "build/test-results/test/TEST-example.ReplayablePropertyTest.xml").readText()
    f.fail("test", "--tests", "example.ReplayablePropertyTest")
    val replayedReport = File(f.dir, "build/test-results/test/TEST-example.ReplayablePropertyTest.xml").readText()

    assertThat(firstReport).contains("seed = 424242", "Original Sample", "Shrunk Sample")
    assertThat(replayedReport).contains("seed = 424242", "arg0: 100")
    assertThat(reportedSample(firstReport)).endsWith(": 100")
  }

  private fun reportedSample(report: String): String {
    val marker = if ("Shrunk Sample" in report) "Shrunk Sample" else "\n    Sample\n"
    val sampleSection = Regex("(?s)${Regex.escape(marker)}.*?\\n-+\\n(.*?)(?:\\n\\s*Original Sample|\\n\\s*\\]\\]>)")
      .find(report)
      ?.groupValues
      ?.get(1)
      ?: error("jqwik report does not contain its sample: $report")
    return sampleSection.lines().map(String::trim).first { it.startsWith("arg") }
  }
}
