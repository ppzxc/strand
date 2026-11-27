import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

abstract class VerifyTestDependencies : DefaultTask() {
  @get:Input
  abstract val testRuntimeComponents: SetProperty<String>

  @get:Input
  abstract val compileComponents: SetProperty<String>

  @get:Input
  abstract val runtimeComponents: SetProperty<String>

  @TaskAction
  fun verify() {
    val instancio = testRuntimeComponents.get().filter { it.startsWith("org.instancio:") }
    if (instancio.isNotEmpty()) {
      throw GradleException("Instancio dependency is forbidden: ${instancio.sorted()}")
    }

    if (testRuntimeComponents.get().none { it.startsWith("net.jqwik:jqwik-engine:") }) {
      throw GradleException("jqwik engine is missing from testRuntimeClasspath")
    }

    val mainJqwik = (compileComponents.get() + runtimeComponents.get()).filter { it.startsWith("net.jqwik:") }
    if (mainJqwik.isNotEmpty()) {
      throw GradleException("jqwik must remain test-only: ${mainJqwik.sorted()}")
    }
    logger.lifecycle("jqwik engine is present on testRuntimeClasspath")
  }
}
