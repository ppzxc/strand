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
  fun `check fails on a SpotBugs finding and records it`() {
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

    val result = fixture.fail("check", "-x", "spotlessCheck")

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(File(dir, "build/reports/spotbugs/main.xml").readText())
      .contains("EQ_ALWAYS_TRUE", "sourcepath=\"p/Sample.java\"", "start=\"6\"")
      .doesNotContain("Generated.class", "External.class")
  }

  @Test
  fun `check passes when the classes have no SpotBugs finding`() {
    val fixture = fixture()
    fixture.buildScript("1")
    fixture.source("p/Clean.java", "package p;\n\npublic final class Clean {\n    private Clean() {}\n}\n")

    val result = fixture.run("spotbugsMain")

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `paired policy exception suppresses only the approved SpotBugs warning`() {
    val fixture = fixture()
    fixture.buildScript(
      "1",
      """
      dependencies { compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5") }
      """.trimIndent(),
    )
    fixture.source(
      "p/PolicyException.java",
      """
      package p;
      import java.lang.annotation.ElementType;
      import java.lang.annotation.Retention;
      import java.lang.annotation.RetentionPolicy;
      import java.lang.annotation.Target;
      @Retention(RetentionPolicy.CLASS)
      @Target(ElementType.METHOD)
      public @interface PolicyException {
          String rule();
          String reason();
          String approvedBy();
          String reviewBy();
      }
      """.trimIndent() + "\n",
    )
    fixture.source(
      "p/Sample.java",
      """
      package p;
      import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
      import java.util.Random;
      public class Sample {
          @SuppressFBWarnings(value = "DMI_RANDOM_USED_ONLY_ONCE", justification = "method-scoped analyzer policy test")
          @PolicyException(rule = "DMI_RANDOM_USED_ONLY_ONCE", reason = "seeded input is part of a golden model", approvedBy = "reviewer", reviewBy = "2099-12-31")
          public int approvedSeed() {
              return new Random(1).nextInt();
          }

          public int unapprovedSeed() {
              return new Random(2).nextInt();
          }
      }
      """.trimIndent() + "\n",
    )

    val result = fixture.report("spotbugsMain")
    val report = File(dir, "build/reports/spotbugs/main.xml").readText()
    val warnings = report.split("<BugInstance ")
      .drop(1)
      .filter { it.contains("type=\"DMI_RANDOM_USED_ONLY_ONCE\"") }

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(warnings).hasSize(1)
    assertThat(warnings.single()).contains("unapprovedSeed")
  }

  @Test
  fun `paired policy exception suppresses only the approved stale primitive field`() {
    val fixture = fixture()
    fixture.buildScript(
      "1",
      """
      dependencies { compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5") }
      """.trimIndent(),
    )
    fixture.source(
      "p/PolicyException.java",
      """
      package p;
      import java.lang.annotation.ElementType;
      import java.lang.annotation.Retention;
      import java.lang.annotation.RetentionPolicy;
      import java.lang.annotation.Target;
      @Retention(RetentionPolicy.CLASS)
      @Target(ElementType.FIELD)
      public @interface PolicyException {
          String rule();
          String reason();
          String approvedBy();
          String reviewBy();
      }
      """.trimIndent() + "\n",
    )
    fixture.source(
      "p/Sample.java",
      """
      package p;
      import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
      public final class Sample extends Thread {
          @SuppressFBWarnings(value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE", justification = "field ownership policy test")
          @PolicyException(rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE", reason = "field is read only by the writer thread", approvedBy = "reviewer", reviewBy = "2099-12-31")
          private boolean approved;
          private boolean unapproved;

          @Override
          public void run() {
              approved = true;
              unapproved = true;
          }

          public boolean isApproved() {
              return approved;
          }

          public boolean isUnapproved() {
              return unapproved;
          }
      }
      """.trimIndent() + "\n",
    )

    val result = fixture.report("spotbugsMain")
    val report = File(dir, "build/reports/spotbugs/main.xml").readText()
    val warnings = report.split("<BugInstance ")
      .drop(1)
      .filter { it.contains("type=\"AT_STALE_THREAD_WRITE_OF_PRIMITIVE\"") }

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(warnings).hasSize(1)
    assertThat(warnings.single()).contains("name=\"unapproved\"")
  }

  @Test
  fun `paired policy exception filter suppresses only the exact SpotBugs method`() {
    val fixture = fixture()
    fixture.buildScript("1")
    fixture.write(
      "config/spotbugs/exclude-filter.xml",
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <FindBugsFilter>
        <Match>
          <Class name="p.Sample"/>
          <Method name="approved" params=""/>
          <Bug pattern="EI_EXPOSE_REP"/>
        </Match>
      </FindBugsFilter>
      """.trimIndent() + "\n",
    )
    fixture.source(
      "p/PolicyException.java",
      """
      package p;
      import java.lang.annotation.ElementType;
      import java.lang.annotation.Retention;
      import java.lang.annotation.RetentionPolicy;
      import java.lang.annotation.Target;
      @Retention(RetentionPolicy.CLASS)
      @Target(ElementType.METHOD)
      public @interface PolicyException {
          String rule();
          String reason();
          String approvedBy();
          String reviewBy();
      }
      """.trimIndent() + "\n",
    )
    fixture.source(
      "p/Sample.java",
      """
      package p;
      public final class Sample {
          private final byte[] approved = new byte[1];
          private final byte[] unapproved = new byte[1];

          @SuppressWarnings("EI_EXPOSE_REP")
          @PolicyException(rule = "EI_EXPOSE_REP", reason = "public identity is required", approvedBy = "reviewer", reviewBy = "2099-12-31")
          public byte[] approved() {
              return approved;
          }

          public byte[] unapproved() {
              return unapproved;
          }
      }
      """.trimIndent() + "\n",
    )

    val result = fixture.report("spotbugsMain")
    val report = File(dir, "build/reports/spotbugs/main.xml").readText()
    val warnings = report.split("<BugInstance ")
      .drop(1)
      .filter { it.contains("type=\"EI_EXPOSE_REP\"") }

    assertThat(result.task(":spotbugsMain")?.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(warnings).hasSize(1)
    assertThat(warnings.single()).contains("unapproved")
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
