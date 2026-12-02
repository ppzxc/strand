package io.github.ppzxc.strand.quality

import net.sourceforge.pmd.PmdAnalysis
import java.nio.file.Files
import java.nio.file.Path

object PmdRuleSetFiles {
  @JvmStatic
  fun add(pmd: PmdAnalysis, name: String) {
    val file = repositoryRoot().resolve("config/pmd").resolve(name)
    pmd.addRuleSet(pmd.newRuleSetLoader().loadFromString(file.toString(), Files.readString(file)))
  }

  private fun repositoryRoot(): Path {
    var directory: Path? = Path.of("").toAbsolutePath()
    while (directory != null && !Files.isRegularFile(directory.resolve("gradle/libs.versions.toml"))) {
      directory = directory.parent
    }
    return checkNotNull(directory) { "Cannot find repository root" }
  }
}
