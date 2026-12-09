import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import io.github.ppzxc.gradle.CompilerWarningCollector
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.nullaway.nullaway
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.api.GradleException
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.publish.PublishingExtension
import java.time.LocalDate
import io.github.ppzxc.gradle.CompilerWarningException

plugins {
  id("strand.java-conventions")
  id("strand.api-compat-conventions")
  id("net.ltgt.nullaway")
  jacoco
  id("com.vanniktech.maven.publish")
  id("org.cyclonedx.bom")
}

private val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
private fun lib(alias: String) = libs.findLibrary(alias).orElseThrow { IllegalStateException("libs 카탈로그에 라이브러리 '$alias'가 없다") }
private fun ver(alias: String) = libs.findVersion(alias).orElseThrow { IllegalStateException("libs 카탈로그에 버전 '$alias'가 없다") }.requiredVersion
private val artifactName = project.name
private val moduleName = "io.github.ppzxc.strand.${project.name.removePrefix("strand-")}"
private val minimumCoverage = "0.90".toBigDecimal()

extensions.configure<PublishingExtension> {
  repositories.maven {
    name = "publicationVerification"
    url = rootProject.layout.buildDirectory.dir("publication-verification/repository").get().asFile.toURI()
  }
}

dependencies {
  errorprone(lib("nullaway"))
  compileOnlyApi(lib("jspecify"))
}

nullaway {
  error()
  requireExplicitNullMarking { error() }
}

val nullawayOptions = providers.fileContents(rootProject.layout.projectDirectory.file("config/nullaway/options.cfg"))
  .asText.map { text -> text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toList() }
tasks.withType<JavaCompile>().configureEach {
  options.errorprone.errorproneArgs.addAll(nullawayOptions)
}

tasks.named<JavaCompile>("compileJava") {
  options.compilerArgs.add("-Xlint:all,-options")
  val collector = CompilerWarningCollector(
    sourceSets.main.get().java.srcDirs.map { it.absolutePath },
    taskName = "compileJava",
    sourceSet = "main",
    targetRelease = 8,
    exceptions = listOf(
      CompilerWarningException(
        "unknown enum constant ElementType.MODULE",
        taskName = "compileJava",
        sourceSet = "main",
        targetRelease = 8,
        reason = "JSpecify @NullMarked targets MODULE, which is unavailable to --release 8.",
        approvedBy = "ppzxc (#478)",
        reviewBy = LocalDate.parse("2027-02-23"),
      ),
      CompilerWarningException(
        "[options] source value 8 is obsolete and will be removed in a future release",
        taskName = "compileJava",
        sourceSet = "main",
        targetRelease = 8,
        reason = "Java 8 release options are reported by javac although the target is intentional.",
        approvedBy = "ppzxc (#478)",
        reviewBy = LocalDate.parse("2027-02-23"),
      ),
      CompilerWarningException(
        "[options] target value 8 is obsolete and will be removed in a future release",
        taskName = "compileJava",
        sourceSet = "main",
        targetRelease = 8,
        reason = "Java 8 release options are reported by javac although the target is intentional.",
        approvedBy = "ppzxc (#478)",
        reviewBy = LocalDate.parse("2027-02-23"),
      ),
      CompilerWarningException(
        "[options] To suppress warnings about obsolete options, use -Xlint:-options.",
        taskName = "compileJava",
        sourceSet = "main",
        targetRelease = 8,
        reason = "Java 8 release options are reported by javac although the target is intentional.",
        approvedBy = "ppzxc (#478)",
        reviewBy = LocalDate.parse("2027-02-23"),
      ),
    ),
  )
  doFirst {
    logging.addStandardOutputListener(collector)
    logging.addStandardErrorListener(collector)
  }
  doLast {
    logging.removeStandardOutputListener(collector)
    logging.removeStandardErrorListener(collector)
    collector.failIfAny()
  }
}

tasks.named<JavaCompile>("compileTestJava") {
  options.errorprone.nullaway { disable() }
}

base {
  archivesName = artifactName
}

tasks.javadoc {
  (options as StandardJavadocDocletOptions).apply {
    addStringOption("Xdoclint:all,-missing", "-quiet")
    addBooleanOption("Werror", true)
    encoding = "UTF-8"
  }
}

tasks.jar {
  manifest {
    attributes(
      "Automatic-Module-Name" to moduleName,
      "Implementation-Title" to artifactName,
      "Implementation-Version" to project.version.toString(),
    )
  }
}

jacoco {
  toolVersion = ver("jacoco")
}

tasks.jacocoTestCoverageVerification {
  violationRules {
    rule {
      limit {
        counter = "LINE"
        value = "COVEREDRATIO"
        minimum = minimumCoverage
      }
      limit {
        counter = "BRANCH"
        value = "COVEREDRATIO"
        minimum = minimumCoverage
      }
    }
  }
}

val verifyDependencies = tasks.register("verifyDependencies") {
  group = "verification"
  description = "외부 런타임 의존성 0, 컴파일 의존성은 JSpecify만 허용하는지 검사한다(같은 저장소의 strand-core 프로젝트는 예외)."
  fun resolved(configurationName: String): Provider<Set<String>> {
    val result = configurations.getByName(configurationName).incoming.resolutionResult
    return result.rootComponent.map { root ->
      result.allComponents.filter { it != root }.map { it.id.displayName }.toSet()
    }
  }
  val modulePath = project.path
  val runtimeComponents = resolved("runtimeClasspath")
  val compileComponents = resolved("compileClasspath")
  val allowedRuntime = objects.setProperty<String>()
  val allowedCompile = objects.setProperty<String>()
  val passedMarker = layout.buildDirectory.file("verifyDependencies/ok")
  val jspecify = lib("jspecify").get()
  allowedCompile.add("${jspecify.module.group}:${jspecify.module.name}:${jspecify.versionConstraint.requiredVersion}")
  allowedRuntime.add("project ':strand-core'")
  allowedCompile.add("project ':strand-core'")
  if (modulePath == ":strand-nio" || modulePath == ":strand-netty") {
    allowedRuntime.add("project ':strand-api'")
    allowedCompile.add("project ':strand-api'")
    allowedCompile.add("com.github.spotbugs:spotbugs-annotations:4.10.5")
    allowedCompile.add("com.google.code.findbugs:jsr305:3.0.2")
  }
  if (modulePath == ":strand-nio" || modulePath == ":strand-netty") {
    val annotations = lib("errorprone-annotations").get()
    allowedCompile.add("${annotations.module.group}:${annotations.module.name}:${annotations.versionConstraint.requiredVersion}")
  }
  if (modulePath == ":strand-api" || modulePath == ":strand-core") {
    val annotations = lib("errorprone-annotations").get()
    allowedCompile.add("${annotations.module.group}:${annotations.module.name}:${annotations.versionConstraint.requiredVersion}")
  }
  if (modulePath == ":strand-netty") {
    allowedCompile.addAll(resolved("compileClasspath").map { components -> components.filter { it.startsWith("io.netty:") }.toSet() })
  }
  inputs.property("runtimeComponents", runtimeComponents)
  inputs.property("compileComponents", compileComponents)
  inputs.property("allowedRuntime", allowedRuntime)
  inputs.property("allowedCompile", allowedCompile)
  outputs.file(passedMarker)
  outputs.cacheIf { true }
  doLast {
    val problems = mutableListOf<String>()
    val runtime = runtimeComponents.get() - allowedRuntime.get()
    if (runtime.isNotEmpty()) {
      problems += "runtimeClasspath에는 ${allowedRuntime.get().sorted()}만 허용된다. 허용 외: ${runtime.sorted()}"
    }
    val unexpected = compileComponents.get() - allowedCompile.get()
    if (unexpected.isNotEmpty()) {
      problems += "compileClasspath에는 ${allowedCompile.get().sorted()}만 허용된다. 허용 외: ${unexpected.sorted()}"
    }
    if (problems.isNotEmpty()) {
      throw GradleException("$modulePath 의존성 0 검사 실패\n" + problems.joinToString("\n") { "  - $it" })
    }
    passedMarker.get().asFile.apply {
      parentFile.mkdirs()
      writeText("ok\n")
    }
  }
}

val verifyPomDescription = tasks.register("verifyPomDescription") {
  group = "verification"
  description = "모듈 build 스크립트가 POM description(project.description)을 지정했는지 검사한다."
  val modulePath = project.path
  val moduleDescription = project.description
  doLast {
    if (moduleDescription.isNullOrBlank()) {
      error("${modulePath}에 description이 없다. 모듈 build.gradle.kts에 description = \"...\"을 지정한다")
    }
  }
}

tasks.check {
  dependsOn(verifyPomDescription, verifyDependencies, tasks.jacocoTestCoverageVerification, tasks.javadoc)
}

mavenPublishing {
  publishToMavenCentral(automaticRelease = true)
  configure(JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = SourcesJar.Sources()))
  coordinates(project.group.toString(), artifactName, project.version.toString())

  if (!providers.gradleProperty("signingInMemoryKey").orNull.isNullOrBlank()) {
    signAllPublications()
  }

  pom {
    name = artifactName
    description = providers.provider { project.description?.takeUnless { it.isBlank() } ?: error("${project.path}에 description이 없다. 모듈 build.gradle.kts에 description = \"...\"을 지정한다") }
    url = "https://github.com/ppzxc/strand"
    licenses {
      license {
        name = "The Apache License, Version 2.0"
        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
        distribution = "repo"
      }
    }
    developers {
      developer {
        id = "ppzxc"
        name = "ppzxc"
        url = "https://github.com/ppzxc"
      }
    }
    scm {
      url = "https://github.com/ppzxc/strand"
      connection = "scm:git:https://github.com/ppzxc/strand.git"
      developerConnection = "scm:git:ssh://git@github.com/ppzxc/strand.git"
    }
  }
}

tasks.cyclonedxBom {
  xmlOutput.unsetConvention()
  componentName.set(artifactName)
  componentGroup.set(project.group.toString())
  componentVersion.set(project.version.toString())
  jsonOutput.set(layout.buildDirectory.file("reports/cyclonedx/bom.json"))
}
