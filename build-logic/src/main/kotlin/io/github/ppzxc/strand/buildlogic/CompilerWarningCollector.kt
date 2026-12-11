package io.github.ppzxc.strand.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.logging.StandardOutputListener
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneOffset

class CompilerWarningCollector(
  private val sourceRoots: List<String>,
  private val taskName: String,
  private val sourceSet: String,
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
    val path = match?.groupValues?.get(1)?.replace('\\', '/')
    if (match == null && !line.trimStart().startsWith("warning:")) return false
    val diagnostic = (match?.groupValues?.get(2) ?: line.substringAfter("warning:")).trim()
    if (exceptions.any { it.applies(diagnostic, taskName, sourceSet, targetRelease) }) return false
    if (path == null) return true
    return sourceRoots.any { path.startsWith(it.replace('\\', '/').trimEnd('/') + "/") }
  }

  fun failIfAny() {
    if (warnings.isNotEmpty()) {
      throw GradleException(
        "main 컴파일 경고 ${warnings.size}건 (경고는 오류로 취급한다)\n" +
          warnings.joinToString("\n") { "  - $it" },
      )
    }
  }

  private companion object {
    const val serialVersionUID = 1L

    val SOURCE_WARNING = Regex("""^\s*(.+\.java):\d+: warning:\s*(.*)$""")
  }
}

data class CompilerWarningException(
  val diagnostic: String,
  val taskName: String,
  val sourceSet: String,
  val targetRelease: Int,
  val reason: String,
  val approvedBy: String,
  val reviewBy: LocalDate,
) : Serializable {
  init {
    require(reason.isNotBlank())
    require(approvedBy.isNotBlank())
  }

  fun applies(diagnostic: String, taskName: String, sourceSet: String, targetRelease: Int) =
    this.diagnostic == diagnostic &&
      this.taskName == taskName &&
      this.sourceSet == sourceSet &&
      this.targetRelease == targetRelease &&
      !LocalDate.now(ZoneOffset.UTC).isAfter(reviewBy)
}
