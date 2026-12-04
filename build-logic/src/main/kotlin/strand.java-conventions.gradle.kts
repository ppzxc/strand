import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.Properties

plugins {
  `java-library`
  id("com.diffplug.spotless")
  id("net.ltgt.errorprone")
}

private val catalog = libsCatalog

repositories {
  mavenCentral()
}

apply(from = requireNotNull(StrandBuild::class.java.getResource("/strand/spotbugs.gradle")).toURI())

java {
  toolchain {
    languageVersion = JavaLanguageVersion.of(StrandBuild.TOOLCHAIN_JAVA_VERSION)
  }
}

tasks.withType<JavaCompile>().configureEach {
  options.release = StrandBuild.JAVA_RELEASE
  options.encoding = "UTF-8"
  options.compilerArgs.addAll(listOf("-Xlint:all,-options", "-Xmaxwarns", "0"))
  options.errorprone.errorproneArgs.addAll(ErrorProneCollection.arguments)
}

tasks.named<JavaCompile>("compileTestJava") {
  // test는 -Werror 없이 린트 경고만 보여 준다.
}

dependencies {
  errorprone(catalog.library("errorprone-core"))
  testImplementation(platform(catalog.library("junit-bom")))
  testImplementation(catalog.library("junit-jupiter"))
  testImplementation(catalog.library("assertj-core"))
  testImplementation(catalog.library("jqwik"))
  testRuntimeOnly(catalog.library("junit-platform-launcher"))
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

val verifyTestDependencies = tasks.register<VerifyTestDependencies>("verifyTestDependencies") {
  group = "verification"
  description = "jqwik is present only on the test classpath and Instancio is absent from the resolved graphs."
  testRuntimeComponents.set(resolvedComponents("testRuntimeClasspath"))
  compileComponents.set(resolvedComponents("compileClasspath"))
  runtimeComponents.set(resolvedComponents("runtimeClasspath"))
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
    palantirJavaFormat(catalog.version("palantir-java-format"))
  }
}
