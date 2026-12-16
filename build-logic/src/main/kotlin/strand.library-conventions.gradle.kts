import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.nullaway.nullaway
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.api.GradleException
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.publish.PublishingExtension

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
  // @NullMarked가 없는 패키지는 OnlyNullMarked에서 검사 대상이 아니라 조용히 넘어간다. 누락을 오류로 만든다.
  requireExplicitNullMarking { error() }
}

val nullawayOptions = providers.fileContents(rootProject.layout.projectDirectory.file("config/nullaway/options.cfg"))
  .asText.map { text -> text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toList() }
tasks.withType<JavaCompile>().configureEach {
  options.errorprone.errorproneArgs.addAll(nullawayOptions)
}

// NullAway는 main과 테스트 소스셋을 같은 정책으로 검사한다. @NullMarked 마커가 있는 패키지만 검사하고,
// 검사 대상 소스셋의 패키지에는 package-info.java로 명시적 마커를 요구한다(NullAwayPolicy/NullMarkedPackageCheck).
// main과 같은 이름의 test 패키지는 main package-info의 @NullMarked를 그대로 상속한다.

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
  // 전송 모듈(strand-nio)은 core와 공통 앱 API(strand-api)에만 의존하고 함께 배포한다. 같은 저장소의 두 프로젝트만 허용한다.
  allowedRuntime.add("project ':strand-core'")
  allowedCompile.add("project ':strand-core'")
  // core는 공통 앱 API에 의존하지 않는다(#312). strand-api 의존은 전송 모듈에만 허용한다.
  if (modulePath == ":strand-nio" || modulePath == ":strand-netty") {
    allowedRuntime.add("project ':strand-api'")
    allowedCompile.add("project ':strand-api'")
    // Transport modules use paired SpotBugs suppression annotations; keep their types compile-only and out of runtime/POM metadata.
    allowedCompile.add("com.github.spotbugs:spotbugs-annotations:${ver("spotbugs")}")
    allowedCompile.add("com.google.code.findbugs:jsr305:3.0.2")
  }
  // All four distribution modules (api, core, nio, netty) use errorprone-annotations for builder patterns.
  val errorproneAnnotations = lib("errorprone-annotations").get()
  allowedCompile.add("${errorproneAnnotations.module.group}:${errorproneAnnotations.module.name}:${errorproneAnnotations.versionConstraint.requiredVersion}")
  // Netty 전송 모듈은 앱이 제공하는 Netty를 컴파일에만 쓴다(compileOnlyApi). 런타임 의존성은 여전히 허용하지 않는다.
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

// POM description은 POM 생성 시점에야 읽혀 늦게 실패하므로, check에서 먼저 누락을 드러낸다.
val verifyPomDescription = tasks.register("verifyPomDescription") {
  group = "verification"
  description = "모듈 build 스크립트가 POM description(project.description)을 지정했는지 검사한다."
  // 구성 시점 값만 캡처한다(구성 캐시 호환).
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

// 배포: Central Portal USER_MANAGED(VALIDATED에서 멈추고 사람이 Publish). jar, sources jar, javadoc jar.
mavenPublishing {
  publishToMavenCentral(automaticRelease = false)
  configure(JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = SourcesJar.Sources()))
  // 좌표를 명시적으로 지정한다.
  coordinates(project.group.toString(), artifactName, project.version.toString())

  // 서명 키(in-memory, CI의 ORG_GRADLE_PROJECT_signingInMemoryKey)가 비어 있지 않을 때만 서명한다.
  // signAllPublications()는 SNAPSHOT이 아닌 버전에서 서명 자격이 없으면 빌드를 실패시킨다
  // (vanniktech 문서, 확인: publishToMavenLocal이 "No configured signatory"로 실패). 그래서 키 없는 로컬 배포는 무서명으로 둔다.
  if (!providers.gradleProperty("signingInMemoryKey").orNull.isNullOrBlank()) {
    signAllPublications()
  }

  pom {
    name = artifactName
    // 모듈 build 스크립트가 정한 project.description을 쓴다(모듈마다 다르다).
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

// SBOM: CycloneDX JSON만 만든다(릴리스 워크플로가 서명해 GitHub Release에 붙인다. Central에는 올리지 않는다).
tasks.cyclonedxBom {
  xmlOutput.unsetConvention()
  // 모듈의 배포 좌표 io.github.ppzxc:<모듈>:<version>으로 기록한다.
  componentName.set(artifactName)
  componentGroup.set(project.group.toString())
  componentVersion.set(project.version.toString())
  jsonOutput.set(layout.buildDirectory.file("reports/cyclonedx/bom.json"))
}
