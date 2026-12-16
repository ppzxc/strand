package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NullMarkedPackageCheckTest {
  private val validPackageInfo = "@NullMarked\npackage p;\n\nimport org.jspecify.annotations.NullMarked;\n"

  @Test
  fun `accepts package-info with JSpecify NullMarked`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-api/src/main/java/p/Sample.java" to "package p;\nclass Sample {}\n",
        "strand-api/src/main/java/p/package-info.java" to validPackageInfo,
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `accepts fully qualified NullMarked in package-info`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-api/src/main/java/p/Sample.java" to "package p;\nclass Sample {}\n",
        "strand-api/src/main/java/p/package-info.java" to "@org.jspecify.annotations.NullMarked\npackage p;\n",
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `rejects package without package-info`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf("strand-api/src/main/java/p/Sample.java" to "package p;\nclass Sample {}\n"),
    )

    assertThat(violations.map { it.path }).containsExactly("strand-api/src/main/java/p/package-info.java")
  }

  @Test
  fun `rejects package-info without JSpecify NullMarked`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-api/src/main/java/p/Sample.java" to "package p;\nclass Sample {}\n",
        "strand-api/src/main/java/p/package-info.java" to "package p;\n",
      ),
    )

    assertThat(violations.map { it.path }).containsExactly("strand-api/src/main/java/p/package-info.java")
  }

  @Test
  fun `test source set inherits main package-info for same package`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-core/src/main/java/p/package-info.java" to validPackageInfo,
        "strand-core/src/test/java/p/SampleTest.java" to "package p;\nclass SampleTest {}\n",
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `rejects test-only package without package-info`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf("strand-core/src/test/java/example/SampleTest.java" to "package example;\nclass SampleTest {}\n"),
    )

    assertThat(violations.map { it.path }).containsExactly("strand-core/src/test/java/example/package-info.java")
  }

  @Test
  fun `rejects duplicate package-info in non-main source set when main provides it`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-core/src/main/java/p/package-info.java" to validPackageInfo,
        "strand-core/src/test/java/p/package-info.java" to validPackageInfo,
        "strand-core/src/test/java/p/SampleTest.java" to "package p;\nclass SampleTest {}\n",
      ),
    )

    assertThat(violations.map { it.path }).containsExactly("strand-core/src/test/java/p/package-info.java")
  }

  @Test
  fun `testFixtures inherits main package-info for same package`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-core/src/main/java/p/package-info.java" to validPackageInfo,
        "strand-core/src/testFixtures/java/p/Fixture.java" to "package p;\nclass Fixture {}\n",
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `rejects testFixtures package without package-info`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf("strand-core/src/testFixtures/java/example/Fixture.java" to "package example;\nclass Fixture {}\n"),
    )

    assertThat(violations.map { it.path }).containsExactly("strand-core/src/testFixtures/java/example/package-info.java")
  }

  @Test
  fun `does not require package-info in source sets without NullAway`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-test-integration/src/test/java/q/SampleTest.java" to "package q;\nclass SampleTest {}\n",
        "strand-support-examples/src/main/java/q/Sample.java" to "package q;\nclass Sample {}\n",
        "build-logic/src/main/java/q/Sample.java" to "package q;\nclass Sample {}\n",
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `rejects NullMarked package-info in source sets without NullAway`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-test-integration/src/test/java/q/package-info.java" to validPackageInfo,
        "strand-test-conformance/src/test/java/q/package-info.java" to validPackageInfo,
        "strand-support-examples/src/main/java/q/package-info.java" to validPackageInfo,
      ),
    )

    assertThat(violations.map { it.path }).containsExactly(
      "strand-support-examples/src/main/java/q/package-info.java",
      "strand-test-conformance/src/test/java/q/package-info.java",
      "strand-test-integration/src/test/java/q/package-info.java",
    )
    assertThat(violations).allSatisfy { violation ->
      assertThat(violation.message).contains("not checked by NullAway")
    }
  }

  @Test
  fun `accepts explicit NullUnmarked package-info in source sets without NullAway`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "strand-test-integration/src/test/java/q/SampleTest.java" to "package q;\nclass SampleTest {}\n",
        "strand-test-integration/src/test/java/q/package-info.java" to
          "@NullUnmarked\npackage q;\n\nimport org.jspecify.annotations.NullUnmarked;\n",
      ),
    )

    assertThat(violations).isEmpty()
  }

  @Test
  fun `ignores sources outside java source sets`() {
    val violations = NullMarkedPackageCheck.verify(
      mapOf(
        "build-logic/src/main/resources/publication-consumer/src/shared/java/io/example/Probe.java" to
          "package io.example;\nclass Probe {}\n",
        "src/Sample.java" to "class Sample {}\n",
      ),
    )

    assertThat(violations).isEmpty()
  }
}
