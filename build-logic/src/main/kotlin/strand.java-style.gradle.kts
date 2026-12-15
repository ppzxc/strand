import io.github.ppzxc.strand.buildlogic.NullMarkedPackageCheck
import io.github.ppzxc.strand.buildlogic.repositoryJavaSources
import java.io.File
import java.nio.file.Path
import net.sourceforge.pmd.PMDConfiguration
import net.sourceforge.pmd.PmdAnalysis
import org.gradle.api.GradleException
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.PathSensitivity

val checkJavaComments = tasks.register("checkJavaComments") {
  group = "verification"
  description = "Checks repository Java style and forbids Java comments and Javadocs."
  val sourceFiles: FileCollection = objects.fileCollection().from(repositoryJavaSources())
  val ruleSetFile = layout.projectDirectory.file("config/pmd/java-style-ruleset.xml")
  val projectRoot = layout.projectDirectory.asFile
  inputs.files(sourceFiles).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(ruleSetFile).withPathSensitivity(PathSensitivity.RELATIVE)
  doLast {
    val rules = ruleSetFile.asFile
    val configuration = PMDConfiguration()
    val findings = PmdAnalysis.create(configuration).use { pmd ->
      pmd.addRuleSet(pmd.newRuleSetLoader().loadFromString(rules.path, rules.readText()))
      sourceFiles.files.forEach { pmd.files().addFile(it.toPath()) }
      pmd.performAnalysisAndCollectReport().violations.map { violation ->
        val path = violation.fileId.absolutePath
          .let { Path.of(it).normalize() }
          .let { projectRoot.toPath().relativize(it).toString().replace('\\', '/') }
        "$path:${violation.beginLine}: ${violation.rule.name}"
      }
    }
    if (findings.isNotEmpty()) {
      throw GradleException("Java 스타일 위반 ${findings.size}개:\n${findings.sorted().joinToString("\n") { "  - $it" }}")
    }
  }
}

val verifyNullMarkedPackages = tasks.register("verifyNullMarkedPackages") {
  group = "verification"
  description = "Checks that every Java source package has a package-info.java with JSpecify @NullMarked."
  val sourceFiles: FileCollection = objects.fileCollection().from(repositoryJavaSources())
  val projectRoot = layout.projectDirectory.asFile
  inputs.files(sourceFiles).withPathSensitivity(PathSensitivity.RELATIVE)
  doLast {
    val rootPath = projectRoot.toPath()
    val sources = sourceFiles.files.associate { file ->
      val relativePath = rootPath.relativize(file.toPath()).toString().replace('\\', '/')
      relativePath to file.readText()
    }
    val violations = NullMarkedPackageCheck.verify(sources)
    if (violations.isNotEmpty()) {
      throw GradleException(
        "NullMarked 패키지 위반 ${violations.size}개:\n" +
          violations.joinToString("\n") { "  - ${it.path}: ${it.message}" },
      )
    }
  }
}

val verifySuppressionBaseline = tasks.register<Exec>("verifySuppressionBaseline") {
  group = "verification"
  description = "Checks analyzer suppressions against the reviewed baseline."
  val baseline = layout.projectDirectory.file("config/policy/suppressions.baseline")
  val script = layout.projectDirectory.file("config/policy/verify-suppressions.py")
  val sources = fileTree(rootDir) {
    include("**/*.java", "**/*.kt", "**/*.kts", "config/spotbugs/exclude-filter.xml", "config/pmd/*.xml")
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
  inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.files(baseline, script).withPathSensitivity(PathSensitivity.RELATIVE)
  val baselineFile = baseline.asFile
  val scriptFile = script.asFile
  val suppressionChecksEnabled = providers.gradleProperty("strand.suppressions.enabled").orNull != "false"
  onlyIf("suppression baseline checks are enabled") { suppressionChecksEnabled }
  commandLine(
    "python3",
    scriptFile.absolutePath,
    "--root",
    rootDir.absolutePath,
    "--baseline",
    baselineFile.absolutePath,
  )
}

tasks.named("check") {
  dependsOn(checkJavaComments, verifyNullMarkedPackages, verifySuppressionBaseline)
}
