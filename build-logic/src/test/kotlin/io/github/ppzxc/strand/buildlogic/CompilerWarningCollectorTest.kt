package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.GradleException
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 병렬 빌드에서 다른 태스크의 출력이 섞여 들어와도 자기 소스의 경고만 센다.
 * (CI에서 strand-nio:compileJava가 병렬로 돈 strand-core:compileTestJava의 경고로 실패한 결함의 회귀 시험.)
 */
class CompilerWarningCollectorTest {
  private val projectRoot = "/w"
  private val mine = "$projectRoot/strand-nio/src/main/java"
  private val foreign =
    "/w/strand-core/src/test/java/p/ConnectionPhaseTest.java:219: warning: [ImmutableEnumChecker] enums should be immutable"
  private val own = "$mine/p/Foo.java:10: warning: [Xlint] something"

  private fun jspecifyException(reviewBy: LocalDate = LocalDate.parse("2099-12-31")) =
    CompilerWarningException(
      diagnostic = "unknown enum constant ElementType.MODULE",
      targetRelease = 8,
      reason = "JSpecify target is unavailable in Java 8.",
      approvedBy = "ppzxc",
      reviewBy = reviewBy,
    )

  private fun collector(
    taskName: String = "compileJava",
    targetRelease: Int = 8,
    sourceRoots: List<String> = listOf(mine),
    projectRoot: String = this.projectRoot,
    reviewBy: LocalDate = LocalDate.parse("2099-12-31"),
    exceptions: List<CompilerWarningException> = listOf(jspecifyException(reviewBy)),
  ) =
    CompilerWarningCollector(
      sourceRoots = sourceRoots,
      projectRoot = projectRoot,
      taskName = taskName,
      targetRelease = targetRelease,
      exceptions = exceptions,
    )

  @Test
  fun `다른 소스 트리의 경고는 세지 않는다`() {
    val c = collector()

    c.onOutput("$foreign\n")

    c.failIfAny()
  }

  @Test
  fun `자기 소스의 경고는 실패시킨다`() {
    val c = collector(taskName = ":strand-nio:compileJava")

    c.onOutput("$foreign\n$own\n")

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining(":strand-nio:compileJava")
      .hasMessageContaining("1건")
      .hasMessageContaining("Foo.java:10")
  }

  @Test
  fun `경로 없는 경고는 병렬 빌드 오탐을 막기 위해 세지 않는다`() {
    val c = collector()

    c.onOutput("warning: [MethodCanBeStatic] This method can be static\n")
    c.onOutput("warning: [deprecation] deprecated API\n")

    c.failIfAny()
  }

  @Test
  fun `Error Prone warnings fail the compile gate`() {
    val c =
      CompilerWarningCollector(
        sourceRoots = listOf(mine),
        projectRoot = projectRoot,
        taskName = "compileJava",
        targetRelease = 8,
        exceptions = emptyList(),
      )

    c.onOutput(
      "$mine/p/Foo.java:10: warning: [MethodCanBeStatic] This method does not reference the enclosing instance and can be static\n",
    )

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("MethodCanBeStatic")
  }

  @Test
  fun `JSpecify 예외와 비슷한 다른 경고는 실패시킨다`() {
    val c = collector()

    c.onOutput("$mine/p/Foo.java:3: warning: unknown enum constant ElementType.MODULES\n")

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("MODULES")
  }

  @Test
  fun `정확한 JSpecify 진단의 승인 예외만 건너뛴다`() {
    val c = collector()

    c.onOutput("$mine/p/Foo.java:3: warning: unknown enum constant ElementType.MODULE\n")
    c.failIfAny()

    c.onOutput("$mine/p/Foo.java:3: warning: [options] source value 8 is obsolete and will be removed in a future release\n")
    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("[options] source value 8 is obsolete")
  }

  @Test
  fun `경로 있는 JSpecify 예외는 승인된 Java 타깃에만 적용한다`() {
    val warning = "$mine/p/Foo.java:3: warning: unknown enum constant ElementType.MODULE\n"

    val target8 = collector(targetRelease = 8)
    target8.onOutput(warning)
    target8.failIfAny()

    val target25 = collector(targetRelease = 25)
    target25.onOutput(warning)
    assertThatThrownBy { target25.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("ElementType.MODULE")
  }

  @Test
  fun `만료된 예외는 경고를 허용하지 않는다`() {
    val c = collector(reviewBy = LocalDate.parse("2020-01-01"))

    c.onOutput("$mine/p/Foo.java:3: warning: unknown enum constant ElementType.MODULE\n")

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("ElementType.MODULE")
  }

  @Test
  fun `자기 소스 경로의 알려진 무해한 경고는 건너뛴다`() {
    val c = collector()

    c.onOutput("$mine/p/Foo.java:3: warning: unknown enum constant ElementType.MODULE\n")

    c.failIfAny()
  }

  @Test
  fun `경로 구분자가 역슬래시여도 자기 소스의 경고를 센다`() {
    val c =
      CompilerWarningCollector(
        sourceRoots = listOf("C:\\w\\strand-nio\\src\\main\\java"),
        projectRoot = "C:\\w",
        taskName = "compileJava",
        targetRelease = 8,
        exceptions = emptyList(),
      )

    c.onOutput("C:\\w\\strand-nio\\src\\main\\java\\p\\Foo.java:10: warning: [Xlint] something\n")

    assertThatThrownBy { c.failIfAny() }.isInstanceOf(GradleException::class.java)
  }

  @Test
  fun `생성 및 외부 소스 경로는 상대 경로 세그먼트로 제외한다`() {
    val segments = listOf("build", ".gradle", "generated", "generated-sources", "vendor", "third-party", "third_party")
    for (segment in segments) {
      val root = "/w/proj/$segment"
      val c = collector(projectRoot = "/w/proj", sourceRoots = listOf(root))

      c.onOutput("$root/p/Foo.java:10: warning: [Xlint] something\n")

      c.failIfAny()
    }
  }

  @Test
  fun `작업공간 상위 경로가 제외 세그먼트여도 오탐하지 않는다`() {
    val c =
      collector(
        projectRoot = "/ci/build/project",
        sourceRoots = listOf("/ci/build/project/src/main/java"),
      )

    c.onOutput("/ci/build/project/src/main/java/p/Foo.java:10: warning: [Xlint] something\n")

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("Foo.java:10")
  }

  @Test
  fun `프로젝트 밖 소스 루트도 제외 세그먼트를 보존한다`() {
    val c =
      collector(
        projectRoot = "/w/proj",
        sourceRoots = listOf("/w/shared/vendor"),
      )

    c.onOutput("/w/shared/vendor/p/Foo.java:10: warning: [Xlint] something\n")

    c.failIfAny()
  }

  @Test
  fun `소스 루트 안 패키지 디렉터리 이름은 제외 대상이 아니다`() {
    val c =
      collector(
        projectRoot = "/w/proj",
        sourceRoots = listOf("/w/proj/src/main/java"),
      )

    c.onOutput("/w/proj/src/main/java/generated/p/Foo.java:10: warning: [Xlint] something\n")

    assertThatThrownBy { c.failIfAny() }
      .isInstanceOf(GradleException::class.java)
      .hasMessageContaining("Foo.java:10")
  }
}
