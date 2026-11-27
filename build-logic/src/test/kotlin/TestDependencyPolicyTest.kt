import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Test-runtime dependency and jqwik-engine requirements for Java modules. */
class TestDependencyPolicyTest {
  @TempDir
  lateinit var dir: File

  private fun fixture(extra: String = ""): BuildFixture =
    BuildFixture(dir, "strand.java-conventions", usesCompatExtension = false).also {
      it.buildScript("0.0.1", extra)
    }

  @Test
  fun `test verification requires the jqwik engine`() {
    val f = fixture()

    val result = f.run("verifyTestDependencies")

    assertThat(result.task(":verifyTestDependencies")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
    assertThat(result.output).contains("jqwik engine")
  }

  @Test
  fun `resolved Instancio test dependency fails verification`() {
    val f = fixture("dependencies { testImplementation(\"org.instancio:instancio-core:5.5.0\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("Instancio").contains("org.instancio:instancio-core")
  }

  @Test
  fun `test verification fails when the jqwik engine is excluded`() {
    val f = fixture("configurations.named(\"testRuntimeClasspath\") { exclude(group = \"net.jqwik\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("jqwik engine")
  }

  @Test
  fun `jqwik on a production classpath fails verification`() {
    val f = fixture("dependencies { implementation(\"net.jqwik:jqwik:1.10.2\") }")

    val result = f.fail("verifyTestDependencies")

    assertThat(result.output).contains("jqwik must remain test-only")
  }
}
