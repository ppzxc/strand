package io.github.ppzxc.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import javax.inject.Inject

abstract class StrandCompatExtension {
  abstract val baselineRepository: Property<String>

  abstract val vectorsPath: Property<String>

  abstract val gitExecutable: Property<String>
}

data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
  override fun compareTo(other: SemVer): Int =
    compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

  override fun toString() = "$major.$minor.$patch"

  companion object {
    private val TAG = Regex("""(\d+)\.(\d+)\.(\d+)""")
    private val VERSION_PREFIX = Regex("""(\d+)\.(\d+)\.(\d+).*""")

    fun parseTag(text: String): SemVer? = TAG.matchEntire(text)?.toSemVer()

    fun parseVersion(text: String): SemVer? = VERSION_PREFIX.matchEntire(text)?.toSemVer()

    private fun MatchResult.toSemVer(): SemVer? {
      val (major, minor, patch) = groupValues.drop(1).map { it.toIntOrNull() ?: return null }
      return SemVer(major, minor, patch)
    }
  }
}

fun selectBaseline(version: SemVer, tags: List<String>): SemVer? =
  tags.mapNotNull(SemVer::parseTag).filter { it < version }.maxOrNull()

fun isPatchOnlyIncrease(version: SemVer, baseline: SemVer): Boolean =
  version.major == baseline.major && version.minor == baseline.minor && version.patch > baseline.patch

abstract class GitBaselineSource : ValueSource<String, GitBaselineSource.Params> {
  interface Params : ValueSourceParameters {
    val projectVersion: Property<String>
    val gitDir: DirectoryProperty
    val gitExecutable: Property<String>
  }

  @get:Inject
  abstract val exec: ExecOperations

  override fun obtain(): String? {
    val version = SemVer.parseVersion(parameters.projectVersion.get()) ?: return null
    val out = ByteArrayOutputStream()
    val err = ByteArrayOutputStream()
    val result = try {
      exec.exec {
        commandLine(parameters.gitExecutable.get(), "tag", "--list")
        workingDir = parameters.gitDir.get().asFile
        environment("LC_ALL", "C")
        standardOutput = out
        errorOutput = err
        isIgnoreExitValue = true
      }
    } catch (e: Exception) {
      if (isExecutableMissing(e, parameters.gitExecutable.get(), parameters.gitDir.get().asFile)) return null
      throw GradleException("git을 실행하지 못했다: ${e.message}", e)
    }
    if (result.exitValue != 0) {
      if ("not a git repository" in err.toString(Charsets.UTF_8)) return null
      throw GradleException("git tag --list 실패(종료 코드 ${result.exitValue}): ${err.toString(Charsets.UTF_8).trim()}")
    }
    return selectBaseline(version, out.toString(Charsets.UTF_8).lines().map { it.trim() })?.toString()
  }
}

private val ENOENT = Regex("""error[=:]\s*2\b""")

fun isExecutableMissing(e: Throwable, gitExecutable: String, workingDir: java.io.File): Boolean =
  workingDir.isDirectory &&
    generateSequence(e) { it.cause }.any {
      it is java.io.IOException &&
        "Cannot run program \"$gitExecutable\"" in (it.message ?: "") &&
        ENOENT.containsMatchIn(it.message ?: "")
    }

fun Project.compatBaselineVersion(): Provider<String> =
  providers.of(GitBaselineSource::class.java) {
    parameters.projectVersion.set(provider { version.toString() })
    parameters.gitDir.set(rootProject.layout.projectDirectory)
    parameters.gitExecutable.set(extensions.getByType(StrandCompatExtension::class.java).gitExecutable)
  }

fun Project.compatHasBaseline(): Provider<Boolean> = compatBaselineVersion().map { true }.orElse(false)

fun Project.compatPatchOnly(): Provider<Boolean> {
  val projectVersion = provider { version.toString() }
  return compatBaselineVersion().zip(projectVersion) { baseline, current ->
    isPatchOnlyIncrease(SemVer.parseVersion(current)!!, SemVer.parseTag(baseline)!!)
  }
}
