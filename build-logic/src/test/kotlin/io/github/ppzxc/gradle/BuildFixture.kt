package io.github.ppzxc.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.UnexpectedBuildFailure
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.tools.ToolProvider

class BuildFixture(
  val dir: File,
  private val plugin: String,
  private val usesCompatExtension: Boolean = true,
  gitRepository: Boolean = true,
  val projectDir: File = dir,
  private val configurationCache: Boolean = true,
  private val strictErrorProne: Boolean = false,
) {

  private var extraScript = ""
  val repo = File(dir, "baseline-repo").also { it.mkdirs() }

  init {
    if (gitRepository) git("init", "-q")
    writeAtRepoRoot(".gitignore", "build/\n.gradle/\nbaseline-repo/\n")
    File("../config/spotbugs").absoluteFile.copyRecursively(File(dir, "config/spotbugs"), overwrite = true)
    File("../config/pmd").absoluteFile.copyRecursively(File(dir, "config/pmd"), overwrite = true)
    File("../config/nullaway").absoluteFile.copyRecursively(File(dir, "config/nullaway"), overwrite = true)
    File("../config/spotless").absoluteFile.copyRecursively(File(dir, "config/spotless"), overwrite = true)
    val catalog = File("../gradle/libs.versions.toml").absoluteFile.invariantSeparatorsPath
    write(
      "settings.gradle.kts",
      """
      rootProject.name = "proj"
      dependencyResolutionManagement { versionCatalogs { create("libs") { from(files("$catalog")) } } }
      """.trimIndent() + "\n",
    )
    write("gradle.properties", "group=g\n")
  }

  fun buildScript(version: String, extra: String = "") {
    extraScript = extra
    writeBuildScript(version)
  }

  fun setVersion(version: String) = writeBuildScript(version)

  private fun writeBuildScript(version: String) {
    write(
      "build.gradle.kts",
      """
      ${if (strictErrorProne || plugin == "java") "" else "import net.ltgt.gradle.errorprone.errorprone\n"}
      import org.gradle.api.tasks.compile.JavaCompile
      plugins { id("$plugin") }
      version = "$version"
      base.archivesName = "lib"
      repositories { mavenCentral() }
      ${if (usesCompatExtension) "strandCompat { baselineRepository = \"${repo.toURI()}\" }" else ""}
      ${if (strictErrorProne || plugin == "java") "" else """
      plugins.withId("net.ltgt.errorprone") {
        tasks.withType<JavaCompile>().configureEach {
          options.errorprone.enabled.set(false)
        }
      }
      """.trimIndent()}
      $extraScript
      """.trimIndent() + "\n",
    )
  }

  fun write(path: String, text: String) = writeTo(projectDir, path, text)

  fun writeAtRepoRoot(path: String, text: String) = writeTo(dir, path, text)

  private fun writeTo(base: File, path: String, text: String) {
    val file = File(base, path)
    file.parentFile.mkdirs()
    file.writeText(text)
  }

  fun source(path: String, text: String) = write("src/main/java/$path", text)

  fun git(vararg args: String): String {
    val process = ProcessBuilder(listOf("git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false") + args)
      .directory(dir).redirectErrorStream(true).start()
    val out = process.inputStream.bufferedReader().readText()
    check(process.waitFor() == 0) { "git ${args.toList()} 실패: $out" }
    return out
  }

  fun commitAndTag(tag: String) {
    git("add", "-A")
    git("commit", "-q", "--allow-empty", "-m", "snapshot $tag")
    git("tag", tag)
  }

  fun publishBaselineJar(version: String, sources: Map<String, String>) {
    val classes = Files.createTempDirectory(dir.toPath(), "cls").toFile()
    val compiler = ToolProvider.getSystemJavaCompiler()
    val srcRoot = Files.createTempDirectory(dir.toPath(), "src").toFile()
    val files = sources.map { (path, text) -> File(srcRoot, path).also { it.parentFile.mkdirs(); it.writeText(text) } }
    val code = compiler.run(null, null, null, "-d", classes.path, *files.map { it.path }.toTypedArray())
    check(code == 0) { "기준선 소스 컴파일 실패" }
    val moduleDir = File(repo, "g/lib/$version").also { it.mkdirs() }
    JarOutputStream(File(moduleDir, "lib-$version.jar").outputStream()).use { jar ->
      classes.walkTopDown().filter { it.isFile }.forEach {
        jar.putNextEntry(JarEntry(it.relativeTo(classes).invariantSeparatorsPath))
        jar.write(it.readBytes())
        jar.closeEntry()
      }
    }
    File(moduleDir, "lib-$version.pom").writeText(
      "<project><modelVersion>4.0.0</modelVersion><groupId>g</groupId><artifactId>lib</artifactId><version>$version</version></project>",
    )
    classes.deleteRecursively()
    srcRoot.deleteRecursively()
  }

  private fun runner(vararg args: String): GradleRunner {
    val cache = if (configurationCache) "--configuration-cache" else "--no-configuration-cache"
    return GradleRunner.create()
      .withProjectDir(projectDir)
      .withPluginClasspath()
      .withArguments(*(args.toList() + cache + "--stacktrace").toTypedArray())
  }

  fun run(vararg args: String): BuildResult = runner(*args).build()

  fun fail(vararg args: String): BuildResult = runner(*args).buildAndFail()

  fun report(vararg args: String): BuildResult =
    try {
      run(*args)
    } catch (failure: UnexpectedBuildFailure) {
      failure.buildResult
    }
}
