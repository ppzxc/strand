package io.github.ppzxc.strand.buildlogic

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.UnexpectedBuildFailure
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.tools.ToolProvider

/**
 * 임시 디렉터리에 git 저장소, 태그, 파일 기반 Maven 저장소(기준선 jar), 벡터를 만들고 GradleRunner로 빌드한다.
 * 태그는 이 임시 저장소에만 만든다.
 *
 * 한계: 벡터 재실행 시나리오의 테스트 의존성(JUnit)은 mavenCentral에서 받으므로 네트워크가 필요하다(CI는 문제없다). 오프라인 로컬에서는 해당 테스트가 실패한다.
 */
class BuildFixture(
  val dir: File,
  private val plugin: String,
  /** `strandCompat { }` 블록(기준선 저장소 지정)을 쓰는 호환성 플러그인인가. */
  private val usesCompatExtension: Boolean = true,
  /** false면 git 저장소를 만들지 않는다. */
  gitRepository: Boolean = true,
  /** Gradle 프로젝트 디렉터리. git 저장소 루트([dir])의 하위 디렉터리일 수 있다. */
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
    // 실제 저장소의 카탈로그를 그대로 쓴다. build-logic 테스트의 작업 디렉터리는 build-logic이다.
    val catalog = File("../gradle/libs.versions.toml").absoluteFile.invariantSeparatorsPath
    write(
      "settings.gradle.kts",
      """
      rootProject.name = "proj"
      dependencyResolutionManagement { versionCatalogs { create("libs") { from(files("$catalog")) } } }
      """.trimIndent() + "\n",
    )
    write(
      "gradle.properties",
      "group=g\nstrand.suppressions.enabled=false\norg.gradle.jvmargs=-Duser.language=en -Duser.country=US -Dfile.encoding=UTF-8\n",
    )
  }

  /** 이 픽스처 프로젝트에 저장소의 PMD 설정을 적용하는 build script 조각. */
  fun pmdApplyScript(): String =
    "apply(from = \"${File("../config/pmd/pmd.gradle").absoluteFile.invariantSeparatorsPath}\")"

  /** 빌드 스크립트를 쓴다. [extra]는 이후 [setVersion]에도 유지된다. */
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
      // 프로젝트 이름과 산출물 이름을 다르게 둬서(프로젝트 이름과 archivesName이 다른 경우를 흉내 낸다) 기준선이 자기 자신으로 해석되지 않게 한다.
      base.archivesName = "lib"
      repositories { mavenCentral() }
      ${if (usesCompatExtension) "strandCompat { baselineRepository = \"${repo.toURI()}\" }" else ""}
      ${if (strictErrorProne || plugin == "java") "" else """
      // TestKit fixtures focus on their named plugin behavior; Error Prone policy has dedicated tests.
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

  /** 프로젝트 디렉터리 기준 경로에 쓴다. */
  fun write(path: String, text: String) = writeTo(projectDir, path, text)

  /** git 저장소 루트 기준 경로에 쓴다. 벡터(`strand-test-conformance/vectors`)는 루트 기준이다. */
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

  /** 지금 작업 트리를 커밋하고 태그를 단다. */
  fun commitAndTag(tag: String) {
    git("add", "-A")
    git("commit", "-q", "--allow-empty", "-m", "snapshot $tag")
    git("tag", tag)
  }

  /** 기준선 jar를 [version]으로 file repo에 직접 만든다. [sources]는 경로(`p/Api.java`) to 소스. */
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

  /** 위반이 있으면 빌드가 실패하는 정책에서도 보고서를 읽어야 하는 시험을 위해 성공과 실패의 결과를 모두 돌려준다. */
  fun report(vararg args: String): BuildResult =
    try {
      run(*args)
    } catch (failure: UnexpectedBuildFailure) {
      failure.buildResult
    }
}
