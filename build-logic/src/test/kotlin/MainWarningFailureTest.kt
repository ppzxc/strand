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
    BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false).also { it.buildScript("0.0.1") }

  @Test
  fun `main 소스의 경고는 compileJava를 실패시킨다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Raw.java", "package p;\npublic class Raw { java.util.List raw() { return new java.util.ArrayList(); } }\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("main 컴파일 경고").contains("Raw.java")
  }

  @Test
  fun `경고 없는 main 소스는 compileJava가 성공한다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source("p/Clean.java", "package p;\npublic class Clean { }\n")

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `기본 비활성 검사는 경고를 보고하고 main 컴파일은 성공한다`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/OptionalWarning.java",
      "package p;\npublic class OptionalWarning { public void test(boolean ok) { if (ok) System.out.println(\"warning: message\"); } }\n",
    )

    val result = f.run("compileJava")

    assertThat(result.output).contains("OptionalWarning.java:2: warning: [MissingBraces]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `final opposing Error Prone advice stays off while PMD requires final`() {
    val f = fixture()
    f.source("p/package-info.java", NULL_MARKED)
    f.source(
      "p/FinalValue.java",
      "package p;\npublic class FinalValue { String value() { final String value = \"ok\"; return value; } }\n",
    )

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).doesNotContain("[UnnecessaryFinal]", "[Var] Unnecessary 'final' modifier")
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
