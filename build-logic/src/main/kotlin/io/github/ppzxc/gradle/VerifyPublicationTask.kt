package io.github.ppzxc.gradle

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

abstract class VerifyPublicationTask : DefaultTask() {
  @get:Input
  abstract val strandVersion: Property<String>

  @get:Input
  abstract val nettyVersion: Property<String>

  @get:InputFile
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val verificationMetadata: RegularFileProperty

  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val repositoryDir: DirectoryProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val gradlewFile: RegularFileProperty

  @get:OutputDirectory
  abstract val workDir: DirectoryProperty

  @get:Inject
  protected abstract val execOperations: ExecOperations

  @get:Inject
  protected abstract val fileSystemOperations: FileSystemOperations

  @TaskAction
  fun verify() {
    val version = strandVersion.get()
    val netty = nettyVersion.get()
    require(netty.isNotBlank()) { "nettyVersion is missing from gradle.properties" }

    val metadataFile = verificationMetadata.get().asFile
    val repository = repositoryDir.get().asFile.absolutePath
    val gradlew = gradlewFile.get().asFile.absolutePath
    val runRoot = workDir.get().asFile

    fileSystemOperations.delete { delete(runRoot) }

    for (transport in listOf("nio", "netty")) {
      for (metadata in listOf("module", "pom")) {
        val consumer = runRoot.resolve("$transport-$metadata")
        writeConsumerProject(consumer, metadataFile)
        execOperations.exec {
          executable = gradlew
          args(
            "-p",
            consumer.absolutePath,
            "--no-configuration-cache",
            "--refresh-dependencies",
            "-PstrandVersion=$version",
            "-PnettyVersion=$netty",
            "-PpublicationTransport=$transport",
            "-PpublicationMetadata=$metadata",
            "-PpublicationRepository=$repository",
            "run",
            "runModular",
            "--console=plain",
          )
        }
      }
    }
  }

  private fun writeConsumerProject(consumer: File, metadataFile: File) {
    val gradleDir = consumer.resolve("gradle")
    gradleDir.mkdirs()
    Files.copy(
      metadataFile.toPath(),
      gradleDir.resolve("verification-metadata.xml").toPath(),
      StandardCopyOption.REPLACE_EXISTING,
    )

    writeFile(consumer, "settings.gradle.kts", "rootProject.name = \"strand-publication-verification\"\n")
    writeFile(consumer, "build.gradle.kts", CONSUMER_BUILD_SCRIPT)
    writeFile(
      consumer,
      "src/shared/java/io/github/ppzxc/strand/publication/ArtifactVersionVerifier.java",
      ARTIFACT_VERSION_VERIFIER,
    )
    writeFile(
      consumer,
      "src/nio/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      NIO_PROBE,
    )
    writeFile(
      consumer,
      "src/netty/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      NETTY_PROBE,
    )
    writeFile(
      consumer,
      "src/modular/nio/java/module-info.java",
      """
      module strand.publication.verification {
          requires io.github.ppzxc.strand.api;
          requires io.github.ppzxc.strand.core;
          requires io.github.ppzxc.strand.nio;
          requires static org.jspecify;
      }
      """.trimIndent() + "\n",
    )
    writeFile(
      consumer,
      "src/modular/netty/java/module-info.java",
      """
      module strand.publication.verification {
          requires io.github.ppzxc.strand.api;
          requires io.github.ppzxc.strand.core;
          requires io.github.ppzxc.strand.netty;
          requires io.netty.transport;
          requires static org.jspecify;
      }
      """.trimIndent() + "\n",
    )
  }

  private fun writeFile(root: File, relativePath: String, content: String) {
    val target = root.resolve(relativePath)
    target.parentFile.mkdirs()
    target.writeText(content)
  }

  private companion object {
    val CONSUMER_BUILD_SCRIPT = """
      import org.gradle.api.artifacts.component.ModuleComponentIdentifier

      plugins {
        application
      }

      val strandVersion = providers.gradleProperty("strandVersion").get()
      val metadata = providers.gradleProperty("publicationMetadata").get()
      val repository = providers.gradleProperty("publicationRepository").get()
      val nettyVersion = providers.gradleProperty("nettyVersion").get()
      val transport = providers.gradleProperty("publicationTransport").get()
      check(transport == "nio" || transport == "netty") { "Unknown publication transport: ${'$'}transport" }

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
                  else -> error("Unknown publication metadata: ${'$'}metadata")
                }
              }
            }
          }
          filter { includeGroup("io.github.ppzxc") }
        }
        mavenCentral()
      }

      dependencies {
        implementation("io.github.ppzxc:strand-${'$'}transport:${'$'}strandVersion")
        if (transport == "netty") implementation("io.netty:netty-transport:${'$'}nettyVersion")
      }

      java {
        toolchain { languageVersion = JavaLanguageVersion.of(25) }
        modularity.inferModulePath = true
      }

      tasks.withType<JavaCompile>().configureEach { options.release.set(11) }
      sourceSets.main { java.setSrcDirs(listOf("src/shared/java", "src/${'$'}transport/java")) }

      val modular = sourceSets.create("modular") {
        java.setSrcDirs(listOf("src/shared/java", "src/${'$'}transport/java", "src/modular/${'$'}transport/java"))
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
          val strandModules = setOf("io.github.ppzxc:strand-api", "io.github.ppzxc:strand-core", "io.github.ppzxc:strand-${'$'}transport")
          val nettyModules = if (transport == "netty") {
            setOf("io.netty:netty-transport", "io.netty:netty-common", "io.netty:netty-buffer", "io.netty:netty-resolver")
          } else {
            emptySet()
          }
          val allowed = strandModules + nettyModules + setOf("org.jspecify:jspecify", "com.google.errorprone:error_prone_annotations")
          val required = strandModules + if (transport == "netty") setOf("io.netty:netty-transport") else emptySet()
          checkedConfigurations.forEach { configuration ->
            val resolved = configuration.incoming.resolutionResult.allComponents.mapNotNull { component ->
              (component.id as? ModuleComponentIdentifier)?.let { "${'$'}{it.group}:${'$'}{it.module}" }
            }.toSet()
            check((resolved - allowed).isEmpty()) {
              "Unexpected resolved modules in ${'$'}{configuration.name}: ${'$'}{(resolved - allowed).sorted()}"
            }
            check((required - resolved).isEmpty()) {
              "Missing resolved modules in ${'$'}{configuration.name}: ${'$'}{(required - resolved).sorted()}"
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
    """.trimIndent() + "\n"

    val ARTIFACT_VERSION_VERIFIER = """
      package io.github.ppzxc.strand.publication;

      import io.github.ppzxc.strand.core.StrandVersion;
      import java.io.IOException;
      import java.net.URISyntaxException;
      import java.net.URL;
      import java.nio.file.Paths;
      import java.util.jar.JarFile;
      import java.util.jar.Manifest;

      final class ArtifactVersionVerifier {
          private ArtifactVersionVerifier() {}

          static void verify(final String[] args, final Class<?>... artifacts) throws IOException, URISyntaxException {
              if (args.length != 1 || !args[0].equals(StrandVersion.get())) {
                  throw new AssertionError("Incorrect core version");
              }
              for (final Class<?> artifact : artifacts) {
                  final URL location = artifact.getProtectionDomain().getCodeSource().getLocation();
                  try (JarFile jar = new JarFile(Paths.get(location.toURI()).toFile())) {
                      final Manifest manifest = jar.getManifest();
                      if (manifest == null
                              || !args[0].equals(manifest.getMainAttributes().getValue("Implementation-Version"))) {
                          throw new AssertionError("Incorrect artifact version for " + artifact.getName());
                      }
                  }
              }
          }
      }
    """.trimIndent() + "\n"

    val NIO_PROBE = """
      package io.github.ppzxc.strand.publication;

      import io.github.ppzxc.strand.api.Observation;
      import io.github.ppzxc.strand.core.StrandVersion;
      import io.github.ppzxc.strand.nio.NioStrandClient;
      import io.github.ppzxc.strand.nio.NioStrandServer;
      import java.io.IOException;
      import java.net.URISyntaxException;

      public final class PublicationProbe {
          private PublicationProbe() {}

          public static void main(final String[] args) throws IOException, URISyntaxException {
              ArtifactVersionVerifier.verify(
                      args, Observation.class, StrandVersion.class, NioStrandClient.class, NioStrandServer.class);
          }
      }
    """.trimIndent() + "\n"

    val NETTY_PROBE = """
      package io.github.ppzxc.strand.publication;

      import io.github.ppzxc.strand.api.Observation;
      import io.github.ppzxc.strand.core.StrandVersion;
      import io.github.ppzxc.strand.netty.NettyStrandClient;
      import io.github.ppzxc.strand.netty.NettyStrandServer;
      import io.netty.channel.EventLoopGroup;
      import java.io.IOException;
      import java.net.URISyntaxException;

      public final class PublicationProbe {
          private PublicationProbe() {}

          public static void main(final String[] args) throws IOException, URISyntaxException {
              ArtifactVersionVerifier.verify(
                      args, Observation.class, StrandVersion.class, NettyStrandClient.class, NettyStrandServer.class);
              if (!EventLoopGroup.class.isInterface()) {
                  throw new AssertionError("Netty transport is unavailable");
              }
          }
      }
    """.trimIndent() + "\n"
  }
}
