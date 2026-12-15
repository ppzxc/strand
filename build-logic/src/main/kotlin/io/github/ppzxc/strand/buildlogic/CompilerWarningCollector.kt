package io.github.ppzxc.strand.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.FileCollection
import org.gradle.api.logging.StandardOutputListener
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneOffset

class CompilerWarningCollector(
  private val sourceRoots: List<String>,
  private val projectRoot: String,
  private val taskName: String,
  private val targetRelease: Int,
  private val exceptions: List<CompilerWarningException>,
) : StandardOutputListener, Serializable {
  private val warnings = mutableListOf<String>()

  override fun onOutput(output: CharSequence) {
    output.lineSequence()
      .filter { "warning:" in it }
      .filter { line -> ownsWarning(line) }
      .forEach { warnings += it.trim() }
  }

  private fun ownsWarning(line: String): Boolean {
    // Gradle forwards every concurrently running task's output to each active task listener, so a
    // warning without a source path cannot be attributed to this task. Never fail on pathless lines.
    val match = SOURCE_WARNING.find(line) ?: return false
    val path = normalizePath(match.groupValues[1])
    val diagnostic = match.groupValues[2].trim()
    if (exceptions.any { it.applies(diagnostic, targetRelease) }) return false
    val sourceRoot = sourceRoots
      .map(::normalizePath)
      .map { it.trimEnd('/') }
      .firstOrNull { root -> isUnder(path, root) }
      ?: return false
    if (isExcluded(sourceRoot)) return false
    return true
  }

  private fun isExcluded(sourceRoot: String): Boolean =
    relativeToProjectRoot(sourceRoot).split('/').any { segment -> segment in EXCLUDED_SEGMENTS }

  private fun relativeToProjectRoot(path: String): String {
    val normalizedRoot = normalizePath(projectRoot).trimEnd('/')
    if (path == normalizedRoot) return ""
    if (path.startsWith("$normalizedRoot/")) return path.substring(normalizedRoot.length + 1)
    val pathSegments = path.split('/')
    val rootSegments = normalizedRoot.split('/')
    var common = 0
    while (common < pathSegments.size && common < rootSegments.size && pathSegments[common] == rootSegments[common]) {
      common++
    }
    return (List(rootSegments.size - common) { ".." } + pathSegments.drop(common)).joinToString("/")
  }

  private fun isUnder(path: String, root: String): Boolean =
    path == root || path.startsWith("$root/")

  fun failIfAny() {
    if (warnings.isNotEmpty()) {
      throw GradleException(
        "$taskName 컴파일 경고 ${warnings.size}건 (경고는 오류로 취급한다)\n" +
          warnings.joinToString("\n") { "  - $it" },
      )
    }
  }

  private companion object {
    const val serialVersionUID = 1L

    val SOURCE_WARNING = Regex("""^\s*(.+\.java):\d+: warning:\s*(.*)$""")

    val EXCLUDED_SEGMENTS = setOf(
      "build",
      ".gradle",
      "generated",
      "generated-sources",
      "vendor",
      "third-party",
      "third_party",
    )

    fun normalizePath(path: String): String = path.replace('\\', '/')
  }
}

class CompilerWarningCollectorState : Serializable {
  var collector: CompilerWarningCollector? = null
  var sourceDirectories: FileCollection? = null
  var projectRoot: String = ""
  var taskName: String = ""
}

object CompilerWarningPolicy {
  val exceptions: List<CompilerWarningException> = listOf(
    CompilerWarningException(
      diagnostic = "unknown enum constant ElementType.MODULE",
      targetRelease = 8,
      reason = "JSpecify @NullMarked targets MODULE, which is unavailable to --release 8.",
      approvedBy = "ppzxc (#478)",
      reviewBy = LocalDate.parse("2027-02-23"),
    ),
  )
}

data class CompilerWarningException(
  val diagnostic: String,
  val targetRelease: Int,
  val reason: String,
  val approvedBy: String,
  val reviewBy: LocalDate,
) : Serializable {
  init {
    require(reason.isNotBlank())
    require(approvedBy.isNotBlank())
  }

  fun applies(diagnostic: String, targetRelease: Int) =
    this.diagnostic == diagnostic &&
      this.targetRelease == targetRelease &&
      !LocalDate.now(ZoneOffset.UTC).isAfter(reviewBy)
}
