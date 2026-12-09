import io.github.ppzxc.gradle.policy.KotlinSuppressionScanner
import io.github.ppzxc.gradle.policy.PmdXPathParser
import io.github.ppzxc.gradle.policy.PolicyRegistryParser
import io.github.ppzxc.gradle.policy.PolicyVerifier
import io.github.ppzxc.gradle.policy.SpotBugsFilterParser
import io.github.ppzxc.gradle.policy.SuppressionScanner
import java.io.File
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import net.sourceforge.pmd.PMDConfiguration
import net.sourceforge.pmd.PmdAnalysis
import org.gradle.api.GradleException
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.PathSensitivity

val repositoryJavaSources = fileTree(rootDir) {
  include("**/*.java")
  exclude(
    "**/build/**",
    "**/.gradle/**",
    ".git/**",
    "**/generated/**",
    "**/vendor/**",
    "**/third-party/**",
    "**/third_party/**",
  )
}

val checkJavaComments = tasks.register("checkJavaComments") {
  group = "verification"
  description = "Checks repository Java style, allowed comments and public API Javadoc."
  val sourceFiles: FileCollection = objects.fileCollection().from(repositoryJavaSources)
  val baseline = layout.projectDirectory.file("docs/quality/java-style-baseline.txt")
  val ruleSetFile = layout.projectDirectory.file("config/pmd/java-style-ruleset.xml")
  val projectRoot = layout.projectDirectory.asFile
  inputs.files(sourceFiles).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(baseline).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(ruleSetFile).withPathSensitivity(PathSensitivity.RELATIVE)
  doLast {
    val rules = ruleSetFile.asFile
    val configuration = PMDConfiguration()
    val current = PmdAnalysis.create(configuration).use { pmd ->
      pmd.addRuleSet(pmd.newRuleSetLoader().loadFromString(rules.path, rules.readText()))
      sourceFiles.files.forEach { pmd.files().addFile(it.toPath()) }
      pmd.performAnalysisAndCollectReport().violations.map { violation ->
        val path = violation.fileId.absolutePath
          .let { Path.of(it).normalize() }
          .let { projectRoot.toPath().relativize(it).toString().replace('\\', '/') }
        "$path:${violation.beginLine}: ${violation.rule.name}"
      }
    }
    val approved = baseline.asFile.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
    val remaining = approved.toMutableList()
    val findings = current.filter { finding ->
      val baselineIndex = remaining.indexOf(finding)
      if (baselineIndex == -1) {
        true
      } else {
        remaining.removeAt(baselineIndex)
        false
      }
    }
    if (findings.isNotEmpty()) {
      throw GradleException("Java 스타일 위반 ${findings.size}개:\n${findings.sorted().joinToString("\n") { "  - $it" }}")
    }
  }
}

val verifyPolicyRegistry = tasks.register("verifyPolicyRegistry") {
  group = "verification"
  description = "Checks analyzer suppressions against the policy exception registry."
  val registry = layout.projectDirectory.file("config/policy/policy-exceptions.xml")
  val spotbugsFilter = layout.projectDirectory.file("config/spotbugs/exclude-filter.xml")
  val javaSources: FileCollection = objects.fileCollection().from(repositoryJavaSources)
  val pmdRuleSets: FileCollection = objects.fileCollection().from(fileTree("config/pmd") { include("*.xml") })
  val kotlinSources: FileCollection = objects.fileCollection().from(
    fileTree(rootDir) {
      include("**/*.kt", "**/*.kts")
      exclude("**/build/**", "**/.gradle/**", ".git/**", "**/generated/**")
    },
  )
  val projectRoot = layout.projectDirectory.asFile
  val todayOverride = providers.gradleProperty("strand.policy.today")
  inputs.file(registry).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(spotbugsFilter).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.files(javaSources).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.files(pmdRuleSets).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.files(kotlinSources).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.property("todayOverride", todayOverride).optional(true)
  doLast {
    val root = projectRoot.toPath()
    fun relative(files: Set<File>) = files.associateBy {
      root.relativize(it.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/')
    }
    val java = SuppressionScanner.scan(relative(javaSources.files)) { path ->
      path.substringAfter("/src/", "").substringBefore('/').ifEmpty { "other" }
    }
    val kotlin = KotlinSuppressionScanner.scan(relative(kotlinSources.files))
    val filterProblems = mutableListOf<String>()
    val matches = SpotBugsFilterParser.parse(spotbugsFilter.asFile, filterProblems, "repository")
    val pmdXpaths = PmdXPathParser.parse(relative(pmdRuleSets.files), filterProblems)
    val parsed = PolicyRegistryParser.parse(registry.asFile)
    val today = todayOverride.orNull?.let(LocalDate::parse) ?: LocalDate.now(ZoneOffset.UTC)
    val problems = java.problems + kotlin.problems + filterProblems + PolicyVerifier.verify(
      parsed, java.found + kotlin.found, today, setOf("repository"), matches, pmdXpaths,
    )
    if (problems.isNotEmpty()) {
      throw GradleException("Policy exception registry is out of sync:\n" + problems.joinToString("\n") { "  - $it" })
    }
  }
}

val checkPolicyExceptions = tasks.register("checkPolicyExceptions") {
  group = "verification"
  description = "Checks analyzer suppressions against the policy exception registry."
  dependsOn(verifyPolicyRegistry)
}

tasks.named("check") {
  dependsOn(checkJavaComments)
  dependsOn(checkPolicyExceptions)
}
