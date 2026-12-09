import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.Properties

plugins {
  `kotlin-dsl`
  alias(libs.plugins.spotless)
  alias(libs.plugins.errorprone)
}

dependencyLocking { lockAllConfigurations() }

apply(from = "../config/spotbugs/spotbugs.gradle")

tasks.processResources {
  from("../config/spotbugs/spotbugs.gradle") {
    into("strand")
  }
  from("../config/pmd") {
    include("*.xml")
  }
  from("../config/errorprone") {
    into("errorprone")
  }
}
apply(from = "../config/pmd/pmd.gradle")

configurations.configureEach {
  incoming.afterResolve {
    val instancio = resolutionResult.allComponents
      .mapNotNull { it.id as? ModuleComponentIdentifier }
      .filter { it.group == "org.instancio" }
    check(instancio.isEmpty()) { "Instancio dependency is forbidden: ${instancio.joinToString { it.displayName }}" }
  }
}

fun Provider<PluginDependency>.asDependency(): Provider<String> = map {
  val version = it.version.requiredVersion
  check(version.isNotEmpty()) { "플러그인 ${it.pluginId}의 버전이 libs.versions.toml에 없다" }
  "${it.pluginId}:${it.pluginId}.gradle.plugin:$version"
}

dependencies {
  errorprone(libs.errorprone.core)
  implementation(libs.plugins.errorprone.asDependency())
  implementation(libs.plugins.nullaway.asDependency())
  implementation(libs.plugins.spotless.asDependency())
  implementation(libs.plugins.maven.publish.asDependency())
  implementation(libs.guava)
  implementation(libs.plugins.cyclonedx.asDependency())
  implementation(libs.plugins.jmh.asDependency())
  implementation(libs.japicmp)
  implementation(libs.pmd.java)
  implementation(libs.archunit)
  implementation(kotlin("compiler-embeddable", embeddedKotlinVersion))

  testImplementation(gradleTestKit())
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.assertj.core)
  testImplementation(kotlin("test-junit5"))
  testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
  useJUnitPlatform()
  testLogging {
    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
  }
}

spotless {
  java {
    val config = providers.fileContents(layout.projectDirectory.file("../config/spotless/spotless.properties"))
      .asText.map { text -> Properties().apply { load(text.reader()) } }.get()
    check(config.getProperty("formatter") == "palantir") { "Unsupported Spotless formatter" }
    palantirJavaFormat(libs.versions.palantir.java.format.get())
  }
}

tasks.withType<JavaCompile>().configureEach {
  options.compilerArgs.addAll(listOf("-Xmaxwarns", "0"))
  options.errorprone.argumentFiles.from(layout.projectDirectory.file("../config/errorprone/checks.cfg"))
}
