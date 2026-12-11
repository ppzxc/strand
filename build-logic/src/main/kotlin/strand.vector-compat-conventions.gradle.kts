import io.github.ppzxc.strand.buildlogic.StrandCompatExtension
import io.github.ppzxc.strand.buildlogic.compatBaselineVersion
import io.github.ppzxc.strand.buildlogic.compatHasBaseline
import io.github.ppzxc.strand.buildlogic.compatPatchOnly
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.file.Files
import org.gradle.api.GradleException

// 기준선 태그의 적합성 벡터를 현재 코드로 다시 실행한다. PATCH만 올랐으면 실패 1건도 빌드 실패, MINOR 이상이면 보고만 한다.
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
    // --full-tree: 경로 인자와 출력 모두 저장소 루트 기준. 하위 디렉터리에서 실행해도 `git show ref:path`와 어긋나지 않는다.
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
  // test 태스크 자체는 돌리지 않는다. 같은 테스트 클래스와 클래스패스만 쓴다.
  val testSourceSet = sourceSets.test
  testClassesDirs = files(testSourceSet.map { it.output.classesDirs })
  classpath = files(testSourceSet.map { it.runtimeClasspath })
  useJUnitPlatform()
  val hasBaseline = compatHasBaseline()
  onlyIf { hasBaseline.get() }

  // 결과를 바꾸는 값은 모두 입력으로 선언한다. 안 그러면 MINOR로 돈 결과가 PATCH에서도 UP-TO-DATE로 재사용된다.
  val extractedDir = baselineVectorsDir
  val vectorsDir = extractBaselineVectors.map { extractedDir.get() }
  inputs.dir(vectorsDir).withPropertyName("baselineVectors").withPathSensitivity(PathSensitivity.RELATIVE)
  val vectorTestFilter = "*VectorConformanceTest.vectors"
  val patchOnly = compatPatchOnly().orElse(false)
  val vectorsPath = compat.vectorsPath
  inputs.property("patchOnly", patchOnly)
  inputs.property("vectorsPath", vectorsPath)

  // 위 inputs 선언과 짝이다: 여기서 실행 시점에 설정하는 값(ignoreFailures, 필터, 시스템 프로퍼티)은 모두 위에서 입력으로 선언돼 있어야 한다.
  // 스크립트 객체를 잡지 않도록 지역 값만 쓴다(configuration cache).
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
