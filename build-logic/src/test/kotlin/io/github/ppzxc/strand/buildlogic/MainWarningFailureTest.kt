package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** main 컴파일 경고 실패(`compileJava`)가 프로젝트의 main 소스 경로에 실제로 연결되어 있는지의 기능 테스트. */
class MainWarningFailureTest {
  @TempDir
  lateinit var dir: File

  private fun fixture() =
    BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true)
      .also { it.buildScript("0.0.1") }

  @Test
  fun `main 소스의 수집 대상 Error Prone finding은 compileJava를 실패시킨다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/Raw.java",
      "package p;\nimport org.jspecify.annotations.NullMarked;\n/** Finding fixture. */\n@NullMarked\npublic class Raw { public static int value; }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [NonFinalStaticField]").contains("Raw.java")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `경고 없는 main 소스는 compileJava가 성공한다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/Clean.java",
      "package p;\nimport org.jspecify.annotations.NullMarked;\n/** Clean fixture. */\n@NullMarked\npublic class Clean { }\n",
    )

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `수집한 비활성 검사와 제안 검사는 main 컴파일을 실패시킨다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/OptionalWarning.java",
      "package p;\nimport org.jspecify.annotations.NullMarked;\n/** Finding fixture. */\n@NullMarked\npublic class OptionalWarning { private int value; public void test(boolean ok) { if (ok) value++; } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.output)
      .contains("warning: [UnusedVariable]")
      .contains("error: [MissingBraces]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `InitializeInline remains active when a local is assigned after declaration`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/SeparateAssignment.java",
      "package p;\nimport org.jspecify.annotations.NullMarked;\n/** Finding fixture. */\n@NullMarked\npublic class SeparateAssignment { int value() { int result; result = 42; return result + hashCode(); } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output).contains("error: [InitializeInline]")
  }

  @Test
  fun `PMD final 스타일을 따르는 Java 8 소스는 compileJava와 pmdMain을 함께 통과한다`() {
    val f = fixture()
    val pmd = File("../config/pmd/pmd.gradle").absoluteFile.invariantSeparatorsPath
    f.buildScript("0.0.1", "apply(from = \"$pmd\")")
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/PolicyStyle.java",
      "package p;\npublic final class PolicyStyle {\n  private final String prefix;\n  public PolicyStyle(final String prefix) { this.prefix = prefix; }\n  public boolean matches(final String input, final boolean enabled) {\n    final String value = prefix + input;\n    return enabled && value.length() > 0;\n  }\n}\n",
    )

    val compile = f.run("compileJava")
    val pmdResult = f.run("pmdMain")

    assertThat(compile.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(pmdResult.task(":pmdMain")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(File(f.dir, "build/reports/pmd/main.xml").readText()).doesNotContain("<violation")
  }

  @Test
  fun `생성 및 외부 소스는 Error Prone 검사 대상에서 제외한다`() {
    val f = fixture()
    f.buildScript("0.0.1", """sourceSets.main { java.srcDirs("build/generated", "vendor") }""")
    f.source("p/package-info.java", NULL_MARKED)
    val requiredViolation = "boolean same(String[] left, String[] right) { return left.equals(right); }"
    f.write("build/generated/p/Generated.java", "package p; class Generated { $requiredViolation }")
    f.write("vendor/p/External.java", "package p; class External { $requiredViolation }")

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).doesNotContain("[ArrayEquals]")
  }

  @Test
  fun `생성 및 외부 소스의 javac 경고도 제외한다`() {
    val f = fixture()
    f.buildScript("0.0.1", """sourceSets.main { java.srcDirs("build/generated", "generated-sources", "vendor") }""")
    f.source("p/package-info.java", NULL_MARKED)
    val raw = "void use() { java.util.List list = new java.util.ArrayList(); }"
    f.write("build/generated/p/Generated.java", "package p; class Generated { $raw }")
    f.write("generated-sources/p/GeneratedSources.java", "package p; class GeneratedSources { $raw }")
    f.write("vendor/p/External.java", "package p; class External { $raw }")

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).doesNotContain("컴파일 경고")
  }

  @Test
  fun `테스트 소스 경고는 compileTestJava를 실패시킨다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Clean.java", "package p; public class Clean {}\n")
    f.write(
      "src/test/java/p/WarnTest.java",
      "package p;\nclass WarnTest { void use() { java.util.List list = new java.util.ArrayList(); } }\n",
    )

    val result = f.fail("compileTestJava")

    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output)
      .contains("compileTestJava")
      .contains("WarnTest.java")
      .contains("rawtypes")
  }

  @Test
  fun `testFixtures 소스 경고는 compileTestFixturesJava를 실패시킨다`() {
    val f = fixture()
    f.buildScript("0.0.1", """apply(plugin = "java-test-fixtures")""")
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Clean.java", "package p; public class Clean {}\n")
    f.write(
      "src/testFixtures/java/p/FixtureWarn.java",
      "package p;\nclass FixtureWarn { void use() { java.util.List list = new java.util.ArrayList(); } }\n",
    )

    val result = f.fail("compileTestFixturesJava")

    assertThat(result.task(":compileTestFixturesJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output)
      .contains("compileTestFixturesJava")
      .contains("FixtureWarn.java")
      .contains("rawtypes")
  }

  @Test
  fun `동적으로 추가한 소스 디렉터리의 경고도 잡는다`() {
    val f = fixture()
    f.buildScript("0.0.1", """sourceSets.main { java.srcDir("extra") }""")
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Clean.java", "package p; public class Clean {}\n")
    f.write(
      "extra/p/Extra.java",
      "package p;\nclass Extra { void use() { java.util.List list = new java.util.ArrayList(); } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output).contains("Extra.java").contains("rawtypes")
  }

  @Test
  fun `태스크를 먼저 실체화해도 나중에 추가한 테스트 소스 디렉터리 경고를 잡는다`() {
    val f = fixture()
    f.buildScript(
      "0.0.1",
      """
      tasks.named<JavaCompile>("compileTestJava").get()
      sourceSets.test { java.srcDir("extra-test") }
      """.trimIndent(),
    )
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Clean.java", "package p; public class Clean {}\n")
    f.write(
      "extra-test/p/ExtraTest.java",
      "package p;\nclass ExtraTest { void use() { java.util.List list = new java.util.ArrayList(); } }\n",
    )

    val result = f.fail("compileTestJava")

    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output)
      .contains("compileTestJava")
      .contains("ExtraTest.java")
      .contains("rawtypes")
  }

  @Test
  fun `java-conventions도 경고 게이트를 적용한다`() {
    val f = BuildFixture(dir, "strand.java-conventions", usesCompatExtension = false)
      .also { it.buildScript("0.0.1") }
    f.source(
      "Sample.java",
      "class Sample { void use() { java.util.List list = new java.util.ArrayList(); } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    assertThat(result.output).contains("compileJava").contains("rawtypes")
  }

  private companion object {
    const val NULL_MARKED = "@org.jspecify.annotations.NullMarked\npackage p;\n"
  }
}
