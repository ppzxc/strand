package io.github.ppzxc.strand.buildlogic

import org.gradle.testkit.runner.TaskOutcome
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files

class JavaStyleCheckTest {
  @Test
  fun `root check works in a fixture without an included build`() {
    val fixture = javaCommentsFixture(configurationCache = false)
    fixture.writeAtRepoRoot("src/Sample.java", "class Sample {}\n")

    val result = fixture.run("check")

    assertThat(result.task(":checkJavaComments")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `checkJavaComments rejects a comment and reports its file and line`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot("src/Sample.java", "class Sample { // line\n}\n")

    val result = fixture.fail("check")

    assertThat(result.output)
      .contains("Java 스타일 위반 1개")
      .contains("CommentContent")
      .contains("src/Sample.java:1")
  }

  @Test
  fun `checkJavaComments rejects license and public API javadoc`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "src/Sample.java",
      """
      /** Copyright 2026 strand authors. */
      public class Sample {
        /** Returns sample value. */
        public String value() { return "sample"; }
      }
      """.trimIndent() + "\n",
    )

    val result = fixture.fail("checkJavaComments")

    assertThat(result.output)
      .contains("Java 스타일 위반 2개")
      .contains("CommentContent")
      .contains("src/Sample.java:1")
      .contains("src/Sample.java:3")
  }

  @Test
  fun `checkJavaComments allows empty method and catch bodies without comments`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "src/Sample.java",
      "class Sample { void noop() {} void run() { try { noop(); } catch (RuntimeException ignored) { } } }\n",
    )

    val result = fixture.run("checkJavaComments")

    assertThat(result.task(":checkJavaComments")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `checkJavaComments allows public API without javadoc`() {
    val fixture = javaCommentsFixture(configurationCache = false)
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/package-info.java",
      "@org.jspecify.annotations.NullMarked\npackage p;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/Sample.java",
      "package p;\npublic class Sample { public String value() { return \"sample\"; } }\n",
    )

    val result = fixture.run("check")

    assertThat(result.task(":checkJavaComments")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.task(":verifyNullMarkedPackages")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `verifyNullMarkedPackages rejects a package without package-info`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/Sample.java",
      "package p;\npublic class Sample {}\n",
    )

    val result = fixture.fail("verifyNullMarkedPackages")

    assertThat(result.output)
      .contains("strand-api/src/main/java/p/package-info.java")
      .contains("package p requires package-info.java")
  }

  @Test
  fun `verifyNullMarkedPackages rejects package-info without NullMarked`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/package-info.java",
      "package p;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/Sample.java",
      "package p;\npublic class Sample {}\n",
    )

    val result = fixture.fail("verifyNullMarkedPackages")

    assertThat(result.output)
      .contains("strand-api/src/main/java/p/package-info.java")
      .contains("must declare package p with JSpecify @NullMarked")
  }

  @Test
  fun `verifyNullMarkedPackages allows test package inherited from main package-info`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/package-info.java",
      "@org.jspecify.annotations.NullMarked\npackage p;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-api/src/test/java/p/SampleTest.java",
      "package p;\nclass SampleTest {}\n",
    )

    val result = fixture.run("verifyNullMarkedPackages")

    assertThat(result.task(":verifyNullMarkedPackages")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `verifyNullMarkedPackages does not require package-info in source sets without NullAway`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-test-integration/src/test/java/q/SampleTest.java",
      "package q;\nclass SampleTest {}\n",
    )

    val result = fixture.run("verifyNullMarkedPackages")

    assertThat(result.task(":verifyNullMarkedPackages")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `verifyNullMarkedPackages rejects NullMarked in source sets without NullAway`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-test-integration/src/test/java/q/package-info.java",
      "@org.jspecify.annotations.NullMarked\npackage q;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-test-integration/src/test/java/q/SampleTest.java",
      "package q;\nclass SampleTest {}\n",
    )

    val result = fixture.fail("verifyNullMarkedPackages")

    assertThat(result.output)
      .contains("strand-test-integration/src/test/java/q/package-info.java")
      .contains("not checked by NullAway")
  }

  @Test
  fun `verifyNullMarkedPackages rejects duplicate test package-info when main provides it`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "strand-api/src/main/java/p/package-info.java",
      "@org.jspecify.annotations.NullMarked\npackage p;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-api/src/test/java/p/package-info.java",
      "@org.jspecify.annotations.NullMarked\npackage p;\n",
    )
    fixture.writeAtRepoRoot(
      "strand-api/src/test/java/p/SampleTest.java",
      "package p;\nclass SampleTest {}\n",
    )

    val result = fixture.fail("verifyNullMarkedPackages")

    assertThat(result.output)
      .contains("strand-api/src/test/java/p/package-info.java")
      .contains("redundant package-info.java")
  }

  @Test
  fun `checkJavaComments rejects non JSpecify nullness imports`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot(
      "src/Sample.java",
      "import org.jetbrains.annotations.Nullable;\nclass Sample {}\n",
    )

    val result = fixture.fail("check")

    assertThat(result.output)
      .contains("Java 스타일 위반 1개")
      .contains("JSpecifyNullness")
      .contains("src/Sample.java:1")
  }

  @Test
  fun `Spotless check rejects malformed Java formatting`() {
    val fixture = BuildFixture(
      Files.createTempDirectory("spotless-style").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
      configurationCache = false,
    )
    fixture.writeAtRepoRoot(
      "build.gradle.kts",
      """
      plugins {
        id("java")
        id("com.diffplug.spotless")
      }
      repositories { mavenCentral() }
      spotless {
        java { palantirJavaFormat("2.103.0") }
      }
      """.trimIndent() + "\n",
    )
    fixture.source("Sample.java", "class Sample{String value(){return \"x\";}}\n")

    val result = fixture.fail("spotlessCheck")

    assertThat(result.output).contains("spotlessJavaCheck").contains("Sample.java")
  }

  @Test
  fun `checkJavaComments ignores generated and third party sources`() {
    val fixture = javaCommentsFixture()
    fixture.writeAtRepoRoot("generated/Sample.java", "class Sample { // generated\n}\n")
    fixture.writeAtRepoRoot("vendor/Sample.java", "class Sample { // vendor\n}\n")
    fixture.writeAtRepoRoot("third-party/Sample.java", "class Sample { // external\n}\n")
    fixture.writeAtRepoRoot("third_party/Sample.java", "class Sample { // external\n}\n")

    val result = fixture.run("checkJavaComments")

    assertThat(result.output).contains("BUILD SUCCESSFUL")
  }

  private fun javaCommentsFixture(configurationCache: Boolean = true): BuildFixture {
    val fixture = BuildFixture(
      Files.createTempDirectory("java-comments").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
      configurationCache = configurationCache,
    )
    fixture.writeAtRepoRoot(
      "build.gradle.kts",
      """
      plugins {
        id("java")
        id("strand.java-style")
      }
      """.trimIndent() + "\n",
    )
    return fixture
  }
}
