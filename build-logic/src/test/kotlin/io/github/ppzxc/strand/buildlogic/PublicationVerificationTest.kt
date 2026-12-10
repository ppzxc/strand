package io.github.ppzxc.strand.buildlogic

import java.io.File
import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import javax.tools.ToolProvider
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PublicationVerificationTest {
  @TempDir
  lateinit var dir: File

  @Test
  fun `unexpected transitive dependency fails verifyPublishedDependencies`() {
    val repo = createSyntheticNioRepo(version = "0.2.0", coreImplVersion = "0.2.0", extraDep = "io.github.ppzxc:strand-leak:1.0")
    val consumer = prepareConsumer("nio", "pom")

    val result = runConsumer(consumer, repo, "0.2.0", "verifyPublishedDependencies", expectSuccess = false)

    assertThat(result.output).contains("Unexpected resolved modules").contains("io.github.ppzxc:strand-leak")
  }

  @Test
  fun `implementation version mismatch fails PublicationProbe`() {
    val repo = createSyntheticNioRepo(version = "0.2.0", coreImplVersion = "0.1.0")
    val consumer = prepareConsumer("nio", "pom")

    val result = runConsumer(consumer, repo, "0.2.0", "run", expectSuccess = false)

    assertThat(result.output).contains("Incorrect artifact version")
  }

  @Test
  fun `missing strand-core pom fails resolution`() {
    val repo = createSyntheticNioRepo(version = "0.2.0", coreImplVersion = "0.2.0")
    File(repo, "io/github/ppzxc/strand-core/0.2.0/strand-core-0.2.0.pom").delete()
    val consumer = prepareConsumer("nio", "pom")

    val result = runConsumer(consumer, repo, "0.2.0", "run", expectSuccess = false)

    assertThat(result.output).contains("Could not find io.github.ppzxc:strand-core:0.2.0")
  }

  private fun prepareConsumer(transport: String, metadata: String): File {
    val consumer = File(dir, "consumer-$transport-$metadata").apply { mkdirs() }
    val resources = listOf(
      "settings.gradle.kts",
      "build.gradle.kts",
      "src/shared/java/io/github/ppzxc/strand/publication/ArtifactVersionVerifier.java",
      "src/nio/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      "src/netty/java/io/github/ppzxc/strand/publication/PublicationProbe.java",
      "src/modular/nio/java/module-info.java",
      "src/modular/netty/java/module-info.java",
    )
    for (path in resources) {
      val target = consumer.resolve(path)
      target.parentFile.mkdirs()
      val stream = checkNotNull(VerifyPublicationTask::class.java.getResourceAsStream("/publication-consumer/$path"))
      stream.use { Files.copy(it, target.toPath()) }
    }
    return consumer
  }

  private fun runConsumer(
    consumer: File,
    repo: File,
    version: String,
    task: String,
    expectSuccess: Boolean,
  ) = GradleRunner.create()
    .withProjectDir(consumer)
    .withArguments(
      "--no-configuration-cache",
      "--offline",
      "-PstrandVersion=$version",
      "-PnettyVersion=4.1.141.Final",
      "-PpublicationTransport=nio",
      "-PpublicationMetadata=pom",
      "-PpublicationRepository=${repo.toURI()}",
      task,
    )
    .let { if (expectSuccess) it.build() else it.buildAndFail() }

  private fun createSyntheticNioRepo(
    version: String,
    coreImplVersion: String,
    extraDep: String? = null,
  ): File {
    val repo = File(dir, "repo").apply { mkdirs() }
    val apiJar = buildJar(
      "api",
      version,
      "io.github.ppzxc.strand.api",
      mapOf("io/github/ppzxc/strand/api/Observation.java" to "package io.github.ppzxc.strand.api; public interface Observation {}"),
      emptyList(),
    )
    val coreJar = buildJar(
      "core",
      coreImplVersion,
      "io.github.ppzxc.strand.core",
      mapOf(
        "io/github/ppzxc/strand/core/StrandVersion.java" to
          "package io.github.ppzxc.strand.core; public final class StrandVersion { public static String get() { return \"$version\"; } }",
      ),
      emptyList(),
    )
    val nioJar = buildJar(
      "nio",
      version,
      "io.github.ppzxc.strand.nio",
      mapOf(
        "io/github/ppzxc/strand/nio/NioStrandClient.java" to "package io.github.ppzxc.strand.nio; public final class NioStrandClient {}",
        "io/github/ppzxc/strand/nio/NioStrandServer.java" to "package io.github.ppzxc.strand.nio; public final class NioStrandServer {}",
      ),
      listOf(apiJar.classesDir, coreJar.classesDir),
    )

    publishPomArtifact(repo, "io.github.ppzxc", "strand-api", version, apiJar.jar, emptyList())
    publishPomArtifact(repo, "io.github.ppzxc", "strand-core", version, coreJar.jar, emptyList())

    val nioDeps = mutableListOf("io.github.ppzxc:strand-api:$version", "io.github.ppzxc:strand-core:$version")
    if (extraDep != null) {
      val (g, a, v) = extraDep.split(":")
      val leakJar = buildJar("leak", v, null, mapOf("leak/Leak.java" to "package leak; public class Leak {}"), emptyList())
      publishPomArtifact(repo, g, a, v, leakJar.jar, emptyList())
      nioDeps += extraDep
    }
    publishPomArtifact(repo, "io.github.ppzxc", "strand-nio", version, nioJar.jar, nioDeps)
    return repo
  }

  private data class BuiltJar(val jar: File, val classesDir: File)

  private fun buildJar(
    name: String,
    implVersion: String,
    autoModuleName: String?,
    sources: Map<String, String>,
    classpathDirs: List<File>,
  ): BuiltJar {
    val srcDir = Files.createTempDirectory(dir.toPath(), "$name-src").toFile()
    val classesDir = Files.createTempDirectory(dir.toPath(), "$name-cls").toFile()
    val files = sources.map { (path, content) -> File(srcDir, path).apply { parentFile.mkdirs(); writeText(content) } }
    val compiler = ToolProvider.getSystemJavaCompiler()
    val args = mutableListOf("-d", classesDir.path)
    if (classpathDirs.isNotEmpty()) {
      args += listOf("-cp", classpathDirs.joinToString(File.pathSeparator) { it.path })
    }
    args += files.map { it.path }
    check(compiler.run(null, null, null, *args.toTypedArray()) == 0) { "Failed to compile $name" }

    val manifest = Manifest().apply {
      mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
      mainAttributes[Attributes.Name.IMPLEMENTATION_VERSION] = implVersion
      if (autoModuleName != null) {
        mainAttributes[Attributes.Name("Automatic-Module-Name")] = autoModuleName
      }
    }
    val jarFile = File(dir, "$name-$implVersion.jar")
    JarOutputStream(jarFile.outputStream(), manifest).use { jar ->
      classesDir.walkTopDown().filter { it.isFile }.forEach { file ->
        jar.putNextEntry(JarEntry(file.relativeTo(classesDir).invariantSeparatorsPath))
        jar.write(file.readBytes())
        jar.closeEntry()
      }
    }
    return BuiltJar(jarFile, classesDir)
  }

  private fun publishPomArtifact(
    repo: File,
    group: String,
    artifact: String,
    version: String,
    jar: File,
    deps: List<String>,
  ) {
    val base = File(repo, "${group.replace('.', '/')}/$artifact/$version").apply { mkdirs() }
    jar.copyTo(File(base, "$artifact-$version.jar"), overwrite = true)
    val depsXml = deps.joinToString("\n") { dep ->
      val (g, a, v) = dep.split(":")
      "    <dependency><groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version><scope>compile</scope></dependency>"
    }
    File(base, "$artifact-$version.pom").writeText(
      """
      <project xmlns="http://maven.apache.org/POM/4.0.0">
        <modelVersion>4.0.0</modelVersion>
        <groupId>$group</groupId>
        <artifactId>$artifact</artifactId>
        <version>$version</version>
        <dependencies>
      $depsXml
        </dependencies>
      </project>
      """.trimIndent() + "\n",
    )
  }
}
