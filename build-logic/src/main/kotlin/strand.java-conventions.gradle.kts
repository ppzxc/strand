import io.github.ppzxc.strand.buildlogic.CompilerWarningCollector
import io.github.ppzxc.strand.buildlogic.CompilerWarningCollectorState
import io.github.ppzxc.strand.buildlogic.CompilerWarningPolicy
import org.gradle.api.GradleException
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.Properties

plugins {
  `java-library`
  id("com.diffplug.spotless")
  id("net.ltgt.errorprone")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun lib(alias: String) = libs.findLibrary(alias).orElseThrow { IllegalStateException("libs 카탈로그에 라이브러리 '$alias'가 없다") }
fun ver(alias: String) = libs.findVersion(alias).orElseThrow { IllegalStateException("libs 카탈로그에 버전 '$alias'가 없다") }.requiredVersion
val pluginClass = object {}.javaClass
val errorProneArguments = checkNotNull(pluginClass.getResourceAsStream("/errorprone/checks.cfg")) {
  "Missing Error Prone policy: checks.cfg"
}.bufferedReader().useLines { lines ->
  lines.map { it.substringBefore('#').trim() }.filter(String::isNotEmpty).toList()
}

repositories {
  mavenCentral()
}

apply(from = requireNotNull(pluginClass.getResource("/strand/spotbugs.gradle")).toURI())

java {
  toolchain {
    languageVersion = JavaLanguageVersion.of(25)
  }
}

tasks.withType<JavaCompile>().configureEach {
  options.release = 8
  options.encoding = "UTF-8"
  options.compilerArgs.addAll(listOf("-Xlint:all,-options", "-Xmaxwarns", "0"))
  options.errorprone.errorproneArgs.addAll(errorProneArguments)
}

sourceSets.configureEach {
  val sourceSet = this
  val sourceSetName = name
  tasks.named<JavaCompile>(compileJavaTaskName) {
    val state = CompilerWarningCollectorState().apply {
      sourceDirectories = sourceSet.java.sourceDirectories
      projectRoot = project.projectDir.absolutePath
      taskName = "$path ($sourceSetName)"
    }
    doFirst {
      val collector = CompilerWarningCollector(
        sourceRoots = state.sourceDirectories?.files?.map { it.absolutePath } ?: emptyList(),
        projectRoot = state.projectRoot,
        taskName = state.taskName,
        targetRelease = options.release.orNull ?: 0,
        exceptions = CompilerWarningPolicy.exceptions,
      )
      state.collector = collector
      logging.addStandardOutputListener(collector)
      logging.addStandardErrorListener(collector)
    }
    doLast {
      val collector = state.collector
      if (collector != null) {
        logging.removeStandardOutputListener(collector)
        logging.removeStandardErrorListener(collector)
        state.collector = null
        collector.failIfAny()
      }
    }
  }
}

dependencies {
  errorprone(lib("errorprone-core"))
  testImplementation(platform(lib("junit-bom")))
  testImplementation(lib("junit-jupiter"))
  testImplementation(lib("assertj-core"))
  testImplementation(lib("jqwik"))
  testRuntimeOnly(lib("junit-platform-launcher"))
}

configurations.configureEach {
  incoming.afterResolve {
    val instancio = resolutionResult.allComponents
      .mapNotNull { it.id as? ModuleComponentIdentifier }
      .filter { it.group == "org.instancio" }
    check(instancio.isEmpty()) { "Instancio dependency is forbidden: ${instancio.joinToString { it.displayName }}" }
  }
}

fun resolvedComponents(configurationName: String): Provider<Set<String>> {
  val result = configurations.getByName(configurationName).incoming.resolutionResult
  return result.rootComponent.map { root ->
    result.allComponents.filter { it != root }.map { it.id.displayName }.toSet()
  }
}

val verifyTestDependencies = tasks.register("verifyTestDependencies") {
  group = "verification"
  description = "jqwik is present only on the test classpath and Instancio is absent from the resolved graphs."
  val testRuntimeComponents = resolvedComponents("testRuntimeClasspath")
  val compileComponents = resolvedComponents("compileClasspath")
  val runtimeComponents = resolvedComponents("runtimeClasspath")
  inputs.property("testRuntimeComponents", testRuntimeComponents)
  inputs.property("compileComponents", compileComponents)
  inputs.property("runtimeComponents", runtimeComponents)
  doLast {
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

tasks.test {
  dependsOn(verifyTestDependencies)
  systemProperty("jqwik.database", layout.buildDirectory.file("jqwik-database").get().asFile.absolutePath)
  // 런타임 매트릭스: Gradle과 컴파일은 JDK 25 그대로 두고 테스트 JVM만 -PtestJavaVersion=<N>으로 바꾼다.
  providers.gradleProperty("testJavaVersion").orNull?.let { version ->
    systemProperty("strand.expectedJavaVersion", version)
    // 매트릭스 실행에서만 테스트 출력(java.version 증거)을 로그로 보인다.
    testLogging.showStandardStreams = true
    javaLauncher = javaToolchains.launcherFor {
      languageVersion = JavaLanguageVersion.of(version.toInt())
    }
  }
  useJUnitPlatform()
  testLogging {
    exceptionFormat = TestExceptionFormat.FULL
  }
}

spotless {
  java {
    val config = providers.fileContents(rootProject.layout.projectDirectory.file("config/spotless/spotless.properties"))
      .asText.map { text -> Properties().apply { load(text.reader()) } }.get()
    check(config.getProperty("formatter") == "palantir") { "Unsupported Spotless formatter" }
    palantirJavaFormat(ver("palantir-java-format"))
  }
}
