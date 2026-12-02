import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class VerifyFrameProperties : DefaultTask() {
  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val reportFile: RegularFileProperty

  @get:Input
  abstract val requiredProperties: ListProperty<String>

  @TaskAction
  fun verify() {
    val xml = reportFile.get().asFile.readText()
    val missing = requiredProperties.get().filterNot { property ->
      "name=\"$property\"" in xml
    }
    if (missing.isNotEmpty()) {
      throw GradleException("Required jqwik frame properties are missing: ${missing.joinToString()}")
    }
    if ("<skipped" in xml) {
      throw GradleException("jqwik frame properties must not be skipped")
    }
  }
}
