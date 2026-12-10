package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RequiredErrorProneChecksTest {
  @TempDir
  lateinit var dir: File

  @Test
  fun `필수 Error Prone 위반은 compileJava를 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source(
      "p/ArrayComparison.java",
      "package p;\npublic class ArrayComparison { boolean same(String[] left, String[] right) { return left.equals(right); } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [ArrayEquals]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `NullAway 오류는 경고 수집 중에도 main 컴파일을 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source("p/NullReturn.java", "package p;\npublic class NullReturn { public String value() { return null; } }\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [NullAway]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `javac 컴파일 오류는 경고 수집 중에도 컴파일을 실패시킨다`() {
    val f = BuildFixture(dir, "strand.internal-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/Broken.java", "package p;\npublic class Broken { String value() { return 123; } }\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: incompatible types")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `내부 Java 컨벤션도 필수 Error Prone 검사를 실행한다`() {
    val f = BuildFixture(dir, "strand.internal-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/ArrayComparison.java", "package p;\npublic class ArrayComparison { boolean same(String[] left, String[] right) { return left.equals(right); } }\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [ArrayEquals]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `플랫폼 클래스를 가리는 타입은 컴파일에 실패한다`() {
    val f = BuildFixture(dir, "strand.internal-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("javax/xml/XMLConstants.java", "package javax.xml;\npublic final class XMLConstants {}\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [BootclasspathShadowing]")
  }
}
