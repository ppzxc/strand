import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

class SpotBugsCheckTest {
  @TempDir
  lateinit var dir: File

  @Test
  fun `check records a SpotBugs finding without failing`() {
    val fixture = fixture()
    fixture.buildScript("1", """sourceSets.main { java.srcDirs("build/generated/java", "vendor/java") }""")
    val sample = """
      package p;

      public class Sample {
          @Override
          public boolean equals(Object other) {
              return true;
          }

          @Override
          public int hashCode() {
              return 1;
          }
      }
      """.trimIndent() + "\n"
    fixture.source("p/Sample.java", sample)
    fixture.write("build/generated/java/p/Generated.java", sample.replace("Sample", "Generated"))
    fixture.write("vendor/java/p/External.java", sample.replace("Sample", "External"))

    val result = fixture.run("check", "-x", "spotlessCheck")

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(File(dir, "build/reports/spotbugs/main.xml").readText())
      .contains("EQ_ALWAYS_TRUE", "sourcepath=\"p/Sample.java\"", "start=\"6\"")
      .doesNotContain("Generated.class", "External.class")
  }

  @Test
  fun `check fails when the analysis classpath omits a compiled dependency`() {
    val fixture = fixture()
    fixture.publishBaselineJar("1", mapOf("deps/Dependency.java" to "package deps; public class Dependency {}"))
    fixture.buildScript("1", """tasks.compileJava { classpath += files("baseline-repo/g/lib/1/lib-1.jar") }""")
    fixture.source("p/Sample.java", "package p; public class Sample extends deps.Dependency {}\n")

    val result = fixture.fail("check", "-x", "spotlessCheck")

    assertThat(result.output).contains("deps.Dependency", "Incomplete SpotBugs analysis")
  }

  @ParameterizedTest
  @ValueSource(booleans = [true, false])
  fun `check fails when the engine report is missing or records an error`(missing: Boolean) {
    val fixture = fixture()
    val damage = if (missing) {
      "check(file.delete())"
    } else {
      """file.writeText(file.readText().replace("errors=\"0\"", "errors=\"1\""))"""
    }
    fixture.buildScript(
      "1",
      """
      val report = layout.buildDirectory.file("reports/spotbugs/main.xml")
      tasks.named("spotbugsMain") {
        doLast {
          val file = report.get().asFile
          $damage
        }
      }
      """.trimIndent(),
    )
    fixture.source("p/Sample.java", "package p; public class Sample {}\n")

    val result = fixture.fail("check", "-x", "spotlessCheck")

    val message = if (missing) "Missing SpotBugs report" else "Incomplete SpotBugs analysis"
    assertThat(result.output).contains(message)
  }

  private fun fixture() =
    BuildFixture(dir, "strand.java-conventions", usesCompatExtension = false, gitRepository = false)
}
