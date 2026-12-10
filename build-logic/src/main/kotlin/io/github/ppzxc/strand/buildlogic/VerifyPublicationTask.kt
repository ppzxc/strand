package io.github.ppzxc.strand.buildlogic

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
        copyConsumerTemplate(consumer, metadataFile)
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

  private fun copyConsumerTemplate(consumer: File, metadataFile: File) {
    val gradleDir = consumer.resolve("gradle")
    gradleDir.mkdirs()
    Files.copy(
      metadataFile.toPath(),
      gradleDir.resolve("verification-metadata.xml").toPath(),
      StandardCopyOption.REPLACE_EXISTING,
    )
    for (path in TEMPLATE_RESOURCES) {
      val target = consumer.resolve(path)
      target.parentFile.mkdirs()
      val stream = checkNotNull(VerifyPublicationTask::class.java.getResourceAsStream("/publication-consumer/$path")) {
        "Missing publication consumer resource: $path"
      }
      stream.use { Files.copy(it, target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }
  }

  private companion object {
    val TEMPLATE_RESOURCES = listOf(
      "settings.gradle.kts",
      "build.gradle.kts",
      "src/shared/java/io/github/ppzxc/strand/publication/ArtifactVersionVerifier.java",
      "src/nio/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      "src/netty/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      "src/modular/nio/java/module-info.java",
      "src/modular/netty/java/module-info.java",
    )
  }
}
