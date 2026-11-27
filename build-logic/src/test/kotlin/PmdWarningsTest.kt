import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class PmdWarningsTest {
  @Test
  fun `check reports built-in PMD violations without failing`() {
    val fixture = fixture()
    fixture.source("Sample.java", "class Sample { void unused() { int value = 42; } }\n")

    fixture.run("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml")
    assertThat(report).exists()
    assertThat(report.readText())
      .contains("version=\"7.29.0\"", "Sample.java\"", "beginline=\"1\"", "rule=\"UnusedLocalVariable\"")
  }

  @Test
  fun `PMD keeps final checks and limits required comments to public and protected methods`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      """package p;
        |class Sample {
        |  String packageMethod(String input) { String suffix = "x"; return input + suffix; }
        |  public String publicMethod(String input) { String suffix = "y"; return input + suffix; }
        |}
        |""".trimMargin(),
    )

    fixture.run("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    val commentRequired = report.lineSequence().filter { "rule=\"CommentRequired\"" in it }.toList()
    assertThat(report)
      .contains("rule=\"LocalVariableCouldBeFinal\"", "rule=\"MethodArgumentCouldBeFinal\"")
      .doesNotContain("rule=\"CommentDefaultAccessModifier\"")
    assertThat(commentRequired).hasSize(1)
    assertThat(commentRequired.single()).contains("method=\"publicMethod\"")
  }

  @Test
  fun `AvoidDuplicateLiterals skips annotation metadata but checks code literals`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      """package p;
        |@interface Marker { String value(); }
        |@Marker("metadata") class First {}
        |@Marker("metadata") class Second {}
        |@Marker("metadata") class Third {}
        |@Marker("metadata") class Fourth {}
        |class Sample {
        |  String first() { return "runtime"; }
        |  String second() { return "runtime"; }
        |  String third() { return "runtime"; }
        |  String fourth() { return "runtime"; }
        |}
        |""".trimMargin(),
    )

    fixture.run("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    val duplicates = report.lineSequence().filter { "rule=\"AvoidDuplicateLiterals\"" in it }.toList()
    assertThat(duplicates).hasSize(1)
    assertThat(duplicates.single()).contains("class=\"Sample\"")
  }

  @Test
  fun `check fails when a nonempty source set has no PMD report`() {
    val fixture = fixture()
    fixture.source("Sample.java", "class Sample {}\n")

    val result = fixture.fail("check", "-x", "pmdMain")

    assertThat(result.output).contains("Missing PMD report", "main.xml")
  }

  @Test
  fun `check fails when PMD cannot analyze a Java file`() {
    val fixture = fixture("tasks.compileJava { enabled = false }")
    fixture.source("Broken.java", "class Broken { this is not valid Java }\n")

    val result = fixture.fail("check")

    assertThat(result.output).contains("PMD analysis failed", "Broken.java")
  }

  @Test
  fun `check excludes generated and external Java sources from PMD`() {
    val external = Files.createTempDirectory("pmd-external").toFile()
    File(external, "External.java").writeText("class External { void unused() { int value = 42; } }\n")
    val fixture = fixture(
      """sourceSets.main { java.srcDirs("build/generated", "${external.invariantSeparatorsPath}") }""",
    )
    fixture.source("Sample.java", "class Sample { void unused() { int value = 42; } }\n")
    fixture.write("build/generated/Generated.java", "class Generated { void unused() { int value = 42; } }\n")

    fixture.run("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).contains("Sample.java").doesNotContain("Generated.java", "External.java")
  }

  private fun fixture(extra: String = ""): BuildFixture {
    val fixture = BuildFixture(
      Files.createTempDirectory("pmd-warnings").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
    )
    val pmd = File("../gradle/pmd.gradle").absoluteFile.invariantSeparatorsPath
    fixture.buildScript("1", "apply(from = \"$pmd\")\n$extra")
    return fixture
  }
}
