package io.github.ppzxc.strand.buildlogic

import org.gradle.api.GradleException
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
    val match = SOURCE_WARNING.find(line)
    val path = match?.groupValues?.get(1)?.let(::normalizePath)
    if (match == null && !line.trimStart().startsWith("warning:")) return false
    val diagnostic = (match?.groupValues?.get(2) ?: line.substringAfter("warning:")).trim()
    if (exceptions.any { it.applies(diagnostic, path == null, targetRelease) }) return false
    if (path == null) return true
    if (isExcluded(path)) return false
    return sourceRoots.any { root -> isUnder(path, normalizePath(root)) }
  }

  private fun isExcluded(path: String): Boolean =
    relativePath(path).split('/').any { segment -> segment in EXCLUDED_SEGMENTS }

  private fun relativePath(path: String): String {
    val normalizedProjectRoot = normalizePath(projectRoot).trimEnd('/')
    if (path == normalizedProjectRoot) return ""
    if (path.startsWith("$normalizedProjectRoot/")) {
      return path.substring(normalizedProjectRoot.length + 1)
    }
    val sourceRoot = sourceRoots
      .map(::normalizePath)
      .map { it.trimEnd('/') }
      .firstOrNull { root -> isUnder(path, root) }
      ?: return path
    if (path == sourceRoot) return ""
    return path.substring(sourceRoot.length + 1)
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
  var sourceRoots: List<String> = emptyList()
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

  fun applies(diagnostic: String, pathless: Boolean, targetRelease: Int) =
    this.diagnostic == diagnostic &&
      (pathless || this.targetRelease == targetRelease) &&
      !LocalDate.now(ZoneOffset.UTC).isAfter(reviewBy)
}
