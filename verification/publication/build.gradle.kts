import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
  application
}

val strandVersion = providers.gradleProperty("strandVersion").get()
val metadata = providers.gradleProperty("publicationMetadata").get()
val repository = providers.gradleProperty("publicationRepository").get()
val nettyVersion = providers.gradleProperty("nettyVersion").get()

repositories {
  exclusiveContent {
    forRepository {
      maven {
        url = uri(repository)
        metadataSources {
          when (metadata) {
            "module" -> gradleMetadata()
            "pom" -> {
              mavenPom()
              ignoreGradleMetadataRedirection()
            }
            else -> error("Unknown publication metadata: $metadata")
          }
        }
      }
    }
    filter { includeGroup("io.github.ppzxc") }
  }
  mavenCentral()
}

dependencies {
  implementation("io.github.ppzxc:strand-nio:$strandVersion")
  implementation("io.github.ppzxc:strand-netty:$strandVersion")
  implementation("io.netty:netty-transport:$nettyVersion")
  compileOnly("org.jspecify:jspecify:1.0.1")
}

dependencyLocking { lockAllConfigurations() }

java {
  toolchain { languageVersion = JavaLanguageVersion.of(25) }
  modularity.inferModulePath = true
}

tasks.withType<JavaCompile>().configureEach { options.release.set(11) }

val modular = sourceSets.create("modular") {
  java.srcDir("src/main/java")
}
configurations[modular.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[modular.compileOnlyConfigurationName].extendsFrom(configurations.compileOnly.get())

val verifyPublishedDependencies = tasks.register("verifyPublishedDependencies") {
  val checkedConfigurations = listOf(
    configurations.compileClasspath.get(),
    configurations.runtimeClasspath.get(),
    configurations[modular.compileClasspathConfigurationName],
    configurations[modular.runtimeClasspathConfigurationName],
  )
  inputs.files(checkedConfigurations)
  doLast {
    val allowed = setOf(
      "io.github.ppzxc:strand-api", "io.github.ppzxc:strand-core", "io.github.ppzxc:strand-nio",
      "io.github.ppzxc:strand-netty", "io.netty:netty-transport", "io.netty:netty-common",
      "io.netty:netty-buffer", "io.netty:netty-resolver", "org.jspecify:jspecify",
      "com.google.errorprone:error_prone_annotations",
    )
    val required = setOf(
      "io.github.ppzxc:strand-api", "io.github.ppzxc:strand-core", "io.github.ppzxc:strand-nio",
      "io.github.ppzxc:strand-netty", "io.netty:netty-transport",
    )
    checkedConfigurations.forEach { configuration ->
      val resolved = configuration.incoming.resolutionResult.allComponents.mapNotNull { component ->
        (component.id as? ModuleComponentIdentifier)?.let { "${it.group}:${it.module}" }
      }.toSet()
      check((resolved - allowed).isEmpty()) {
        "Unexpected resolved modules in ${configuration.name}: ${(resolved - allowed).sorted()}"
      }
      check((required - resolved).isEmpty()) {
        "Missing resolved modules in ${configuration.name}: ${(required - resolved).sorted()}"
      }
    }
  }
}

application {
  mainClass = "io.github.ppzxc.strand.publication.PublicationProbe"
}
tasks.named<JavaExec>("run") {
  dependsOn(verifyPublishedDependencies)
  args(strandVersion)
}

tasks.register<JavaExec>("runModular") {
  dependsOn(modular.classesTaskName)
  dependsOn(verifyPublishedDependencies)
  classpath = modular.runtimeClasspath
  mainModule = "strand.publication.verification"
  mainClass = "io.github.ppzxc.strand.publication.PublicationProbe"
  args(strandVersion)
}
