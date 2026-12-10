import java.io.File
import java.nio.file.Path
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
  description = "Checks repository Java style and forbids Java comments and Javadocs."
  val sourceFiles: FileCollection = objects.fileCollection().from(repositoryJavaSources)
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

tasks.named("check") {
  dependsOn(checkJavaComments)
}
