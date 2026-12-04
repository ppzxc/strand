import io.github.ppzxc.gradle.policy.KotlinSuppressionScanner
import io.github.ppzxc.gradle.policy.PolicyRegistryParser
import io.github.ppzxc.gradle.policy.PmdXPathParser
import io.github.ppzxc.gradle.policy.PolicyVerifier
import io.github.ppzxc.gradle.policy.SpotBugsFilterParser
import io.github.ppzxc.gradle.policy.SuppressionScanner
import java.time.LocalDate
import java.time.ZoneOffset
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class UtcPolicyDate : ValueSource<String, ValueSourceParameters.None> {
  override fun obtain(): String = LocalDate.now(ZoneOffset.UTC).toString()
}

abstract class VerifyPolicyRegistry : DefaultTask() {
  @get:InputFile
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val registry: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val spotbugsFilter: RegularFileProperty

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val javaSources: ConfigurableFileCollection

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val kotlinSources: ConfigurableFileCollection

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val pmdRuleSets: ConfigurableFileCollection

  @get:Input
  abstract val today: Property<String>

  @get:Internal
  abstract val projectRoot: DirectoryProperty

  @TaskAction
  fun verify() {
    val root = projectRoot.get().asFile.toPath()
    fun relative(files: Set<java.io.File>) = files.associateBy {
      root.relativize(it.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/')
    }
    val java = SuppressionScanner.scan(relative(javaSources.files)) { path ->
      path.substringAfter("/src/", "").substringBefore('/').ifEmpty { "other" }
    }
    val kotlin = KotlinSuppressionScanner.scan(relative(kotlinSources.files))
    val filterProblems = mutableListOf<String>()
    val matches = SpotBugsFilterParser.parse(spotbugsFilter.get().asFile, filterProblems, "repository")
    val pmdXpaths = PmdXPathParser.parse(relative(pmdRuleSets.files), filterProblems)
    val parsed = PolicyRegistryParser.parse(registry.get().asFile)
    val problems = java.problems + kotlin.problems + filterProblems + PolicyVerifier.verify(
      parsed, java.found + kotlin.found, LocalDate.parse(today.get()), setOf("repository"), matches, pmdXpaths,
    )
    if (problems.isNotEmpty()) {
      throw GradleException("Policy exception registry is out of sync:\n" + problems.joinToString("\n") { "  - $it" })
    }
  }
}
