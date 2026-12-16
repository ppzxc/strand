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
  fun `주석 없는 빈 catch는 Error Prone이 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source(
      "p/EmptyCatchSample.java",
      "package p;\npublic class EmptyCatchSample { void run() { try { System.nanoTime(); } catch (RuntimeException ignored) {} } }\n",
    )

    val result = f.fail("compileJava")

    assertThat(result.output).contains("[EmptyCatch]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `의도적 무시 호출이 있는 catch는 Error Prone을 통과한다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source(
      "p/IgnoredCatchSample.java",
      "package p;\npublic class IgnoredCatchSample { void run() { try { System.nanoTime(); } catch (RuntimeException ignored) { ignore(); } } static void ignore() {} }\n",
    )

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `NullAway 오류는 경고 수집 중에도 main 컴파일을 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source("p/NullReturn.java", "package p;\npublic class NullReturn { public String value() { return null; } }\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [NullAway]").doesNotContain("AddNullMarkedToClass")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `패키지 NullMarked만으로 클래스가 컴파일된다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source("p/Clean.java", "package p;\npublic class Clean { public String value() { return \"ok\"; } }\n")

    val result = f.run("compileJava")

    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `패키지 마킹이 없으면 RequireExplicitNullMarking으로 컴파일이 실패한다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/Missing.java", "package p;\npublic class Missing {}\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [RequireExplicitNullMarking]")
    assertThat(result.task(":compileJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `package-info에 NullMarked가 없으면 AddNullMarkedToPackageInfo로 컴파일이 실패한다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "package p;\n")
    f.source("p/Missing.java", "package p;\npublic class Missing {}\n")

    val result = f.fail("compileJava")

    assertThat(result.output).contains("error: [AddNullMarkedToPackageInfo]")
  }

  @Test
  fun `테스트 소스도 패키지 NullMarked가 없으면 컴파일이 실패한다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.source("p/Clean.java", "package p;\npublic class Clean {}\n")
    f.write("src/test/java/q/MissingTest.java", "package q;\nclass MissingTest {}\n")

    val result = f.fail("compileTestJava")

    assertThat(result.output).contains("error: [RequireExplicitNullMarking]")
    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `main과 같은 패키지의 테스트 NullAway 오류는 compileTestJava를 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.write(
      "src/test/java/p/NullReturnTest.java",
      "package p;\nclass NullReturnTest { String value() { return null; } }\n",
    )

    val result = f.fail("compileTestJava")

    assertThat(result.output).contains("error: [NullAway]")
    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `main과 같은 패키지의 깨끗한 테스트는 compileTestJava를 통과한다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.write(
      "src/test/java/p/CleanTest.java",
      "package p;\nclass CleanTest { String value() { return \"ok\"; } }\n",
    )

    val result = f.run("compileTestJava")

    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `테스트 전용 패키지 NullAway 오류는 compileTestJava를 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.write("src/test/java/q/package-info.java", "@org.jspecify.annotations.NullMarked\npackage q;\n")
    f.write(
      "src/test/java/q/NullReturnTest.java",
      "package q;\nclass NullReturnTest { String value() { return null; } }\n",
    )

    val result = f.fail("compileTestJava")

    assertThat(result.output).contains("error: [NullAway]")
    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `테스트 전용 패키지 package-info에 NullMarked가 없으면 compileTestJava를 실패시킨다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also { it.buildScript("0.0.1") }
    f.write("src/test/java/q/package-info.java", "package q;\n")
    f.write("src/test/java/q/CleanTest.java", "package q;\nclass CleanTest {}\n")

    val result = f.fail("compileTestJava")

    assertThat(result.output).contains("error: [AddNullMarkedToPackageInfo]")
    assertThat(result.task(":compileTestJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
  }

  @Test
  fun `testFixtures도 같은 NullAway 규칙을 받는다`() {
    val f = BuildFixture(dir, "strand.library-conventions", usesCompatExtension = false, strictErrorProne = true).also {
      it.buildScript("0.0.1", extra = "apply(plugin = \"java-test-fixtures\")")
    }
    f.source("p/package-info.java", "@org.jspecify.annotations.NullMarked\npackage p;\n")
    f.write(
      "src/testFixtures/java/p/NullReturnFixture.java",
      "package p;\nclass NullReturnFixture { String value() { return null; } }\n",
    )

    val result = f.fail("compileTestFixturesJava")

    assertThat(result.output).contains("error: [NullAway]")
    assertThat(result.task(":compileTestFixturesJava")!!.outcome).isEqualTo(TaskOutcome.FAILED)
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
