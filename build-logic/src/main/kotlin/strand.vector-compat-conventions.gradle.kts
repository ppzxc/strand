import io.github.ppzxc.gradle.StrandCompatExtension
import io.github.ppzxc.gradle.compatBaselineVersion
import io.github.ppzxc.gradle.compatHasBaseline
import io.github.ppzxc.gradle.compatPatchOnly
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.file.Files
import org.gradle.api.GradleException

plugins {
  java
  id("strand.compat-baseline")
}

val compat = extensions.getByType<StrandCompatExtension>()
val baselineVersion = compatBaselineVersion()
val baselineVectorsDir = layout.buildDirectory.dir("compat/baseline-vectors")
val extractBaselineVectors = tasks.register("extractBaselineVectors") {
  group = "verification"
  description = "기준선 태그의 벡터 디렉터리를 git에서 꺼낸다."
  doNotTrackState("git 태그 내용에 의존하고 태그는 입력 파일이 아니다")
  val baseline = baselineVersion
  val vectorsPath = compat.vectorsPath
  val gitDir = rootProject.layout.projectDirectory
  val gitExecutable = compat.gitExecutable
  val outputDir = baselineVectorsDir
  inputs.property("baseline", baseline).optional(true)
  inputs.property("vectorsPath", vectorsPath)
  outputs.dir(outputDir)
  doLast {
    val out = outputDir.get().asFile
    out.deleteRecursively()
    out.mkdirs()
    if (!baseline.isPresent) return@doLast
    fun git(stdout: OutputStream, vararg args: String) {
      val errFile = Files.createTempFile("strand-git-err-", ".tmp").toFile()
      try {
        val process = ProcessBuilder(listOf(gitExecutable.get()) + args)
          .directory(gitDir.asFile)
          .redirectError(errFile)
          .start()
        process.inputStream.copyTo(stdout)
        val exitValue = process.waitFor()
        if (exitValue != 0) {
          val errText = errFile.readText(Charsets.UTF_8).trim()
          throw GradleException("git ${args.joinToString(" ")} 실패: $errText")
        }
      } finally {
        errFile.delete()
      }
    }
    val ref = "refs/tags/${baseline.get()}"
    val listing = ByteArrayOutputStream()
    git(listing, "ls-tree", "--full-tree", "-r", "--name-only", "-z", ref, "--", vectorsPath.get())
    val files = listing.toString(Charsets.UTF_8).split('\u0000').filter { it.isNotEmpty() }
    if (files.isEmpty()) {
      throw GradleException("기준선 태그 ${baseline.get()}에 ${vectorsPath.get()}가 없다")
    }
    for (path in files) {
      val target = out.resolve(path)
      target.parentFile.mkdirs()
      target.outputStream().use { git(it, "show", "$ref:$path") }
    }
  }
}

val baselineVectorTest = tasks.register<Test>("baselineVectorTest") {
  group = "verification"
  description = "기준선 태그의 벡터를 현재 코드로 실행한다."
  val testSourceSet = sourceSets.test
  testClassesDirs = files(testSourceSet.map { it.output.classesDirs })
  classpath = files(testSourceSet.map { it.runtimeClasspath })
  useJUnitPlatform()
  val hasBaseline = compatHasBaseline()
  onlyIf { hasBaseline.get() }

  val extractedDir = baselineVectorsDir
  val vectorsDir = extractBaselineVectors.map { extractedDir.get() }
  inputs.dir(vectorsDir).withPropertyName("baselineVectors").withPathSensitivity(PathSensitivity.RELATIVE)
  val vectorTestFilter = "*VectorConformanceTest.vectors"
  val patchOnly = compatPatchOnly().orElse(false)
  val vectorsPath = compat.vectorsPath
  inputs.property("patchOnly", patchOnly)
  inputs.property("vectorsPath", vectorsPath)

  doFirst {
    ignoreFailures = !patchOnly.get()
    filter.includeTestsMatching(vectorTestFilter)
    systemProperty(
      "strand.conformance.vectors.dir",
      vectorsDir.get().asFile.resolve(vectorsPath.get()).absolutePath,
    )
  }
}

tasks.named("check") {
  dependsOn(baselineVectorTest)
}
