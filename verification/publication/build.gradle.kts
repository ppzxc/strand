import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
  application
}

val strandVersion = providers.gradleProperty("strandVersion").get()
val metadata = providers.gradleProperty("publicationMetadata").get()
val repository = providers.gradleProperty("publicationRepository").get()
val nettyVersion = providers.gradleProperty("nettyVersion").get()
val transport = providers.gradleProperty("publicationTransport").get()
check(transport == "nio" || transport == "netty") { "Unknown publication transport: $transport" }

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
  implementation("io.github.ppzxc:strand-$transport:$strandVersion")
  if (transport == "netty") implementation("io.netty:netty-transport:$nettyVersion")
}

dependencyLocking { lockAllConfigurations() }

java {
  toolchain { languageVersion = JavaLanguageVersion.of(25) }
  modularity.inferModulePath = true
}

tasks.withType<JavaCompile>().configureEach { options.release.set(11) }
sourceSets.main { java.setSrcDirs(listOf("src/shared/java", "src/$transport/java")) }

val modular = sourceSets.create("modular") {
  java.setSrcDirs(listOf("src/shared/java", "src/$transport/java", "src/modular/$transport/java"))
}
configurations[modular.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[modular.compileOnlyConfigurationName].extendsFrom(configurations.compileOnly.get())

val checkedConfigurations = listOf(
  configurations.compileClasspath.get(),
  configurations.runtimeClasspath.get(),
  configurations[modular.compileClasspathConfigurationName],
  configurations[modular.runtimeClasspathConfigurationName],
)
val verifyPublishedDependencies = tasks.register("verifyPublishedDependencies") {
  inputs.files(checkedConfigurations)
  doLast {
    val strandModules = setOf("io.github.ppzxc:strand-api", "io.github.ppzxc:strand-core", "io.github.ppzxc:strand-$transport")
    val nettyModules = if (transport == "netty") {
      setOf("io.netty:netty-transport", "io.netty:netty-common", "io.netty:netty-buffer", "io.netty:netty-resolver")
    } else {
      emptySet()
    }
    val allowed = strandModules + nettyModules + setOf("org.jspecify:jspecify", "com.google.errorprone:error_prone_annotations")
    val required = strandModules + if (transport == "netty") setOf("io.netty:netty-transport") else emptySet()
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
