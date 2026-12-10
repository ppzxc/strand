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
  fun `final opposing Error Prone advice stays off while PMD requires final`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/FinalValue.java",
      "package p;\nimport org.jspecify.annotations.NullMarked;\n/** Final fixture. */\n@NullMarked\npublic class FinalValue { String value() { final String value = \"ok\"; return value + hashCode(); } }\n",
    )

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).doesNotContain("[UnnecessaryFinal]", "[Var] Unnecessary 'final' modifier", "[Varifier]")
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

  private companion object {
    const val NULL_MARKED = "@org.jspecify.annotations.NullMarked\npackage p;\n"
  }
}
