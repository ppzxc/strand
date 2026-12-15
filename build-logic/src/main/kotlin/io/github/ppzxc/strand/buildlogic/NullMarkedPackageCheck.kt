package io.github.ppzxc.strand.buildlogic

data class NullMarkedViolation(val path: String, val message: String)

object NullMarkedPackageCheck {
  private val sourcePath = Regex("""^(?:([^/]+)/)?src/([^/]+)/java/(.*/)?([^/]+\.java)$""")
  private val qualifiedAnnotation = Regex("""@org\.jspecify\.annotations\.NullMarked\b""")
  private val simpleAnnotation = Regex("""(?<![\w.])@NullMarked\b""")
  private val importDeclaration = Regex("""import\s+org\.jspecify\.annotations\.NullMarked\s*;""")

  private data class SourceKey(val module: String?, val sourceSet: String, val packageDir: String)

  private data class SourceFile(
    val path: String,
    val key: SourceKey,
    val fileName: String,
  )

  fun verify(sources: Map<String, String>): List<NullMarkedViolation> {
    val parsedSources = sources.mapNotNull { (path, content) -> parse(path)?.let { it to content } }
    val sourceDirs = parsedSources
      .map { (source, _) -> source.key to source.fileName }
      .filter { (_, fileName) -> fileName != "package-info.java" }
      .map { (key, _) -> key }
      .toSet()
    val packageInfos = parsedSources
      .filter { (source, _) -> source.fileName == "package-info.java" }
      .associate { (source, content) -> source.key to Pair(source.path, content) }
    val violations = mutableListOf<NullMarkedViolation>()

    for ((key, info) in packageInfos) {
      val (path, content) = info
      if (key.sourceSet != "main" && mainKey(key)?.let(packageInfos::get) != null) {
        violations += NullMarkedViolation(
          path,
          "redundant package-info.java: main package-info.java already declares package ${packageName(key)}",
        )
      }
      if (!isValidPackageInfo(content, packageName(key))) {
        violations += NullMarkedViolation(
          path,
          "package-info.java must declare package ${packageName(key)} with JSpecify @NullMarked",
        )
      }
    }

    for (key in sourceDirs) {
      val sameDirInfo = packageInfos[key]
      if (sameDirInfo != null) continue
      val mainInfo = mainKey(key)?.let(packageInfos::get)
      if (key.sourceSet != "main" && mainInfo != null) continue
      val expectedPath = expectedPackageInfoPath(key)
      violations += NullMarkedViolation(
        expectedPath,
        "package ${packageName(key)} requires package-info.java with JSpecify @NullMarked",
      )
    }

    return violations.sortedBy { it.path }
  }

  private fun parse(path: String): SourceFile? {
    val match = sourcePath.matchEntire(path) ?: return null
    val module = match.groupValues[1].ifEmpty { null }
    val sourceSet = match.groupValues[2]
    val packageDir = match.groupValues[3].trimEnd('/').ifEmpty { "" }
    val fileName = match.groupValues[4]
    if (fileName == "module-info.java") return null
    return SourceFile(path, SourceKey(module, sourceSet, packageDir), fileName)
  }

  private fun mainKey(key: SourceKey): SourceKey? =
    if (key.sourceSet == "main") null else key.copy(sourceSet = "main")

  private fun packageName(key: SourceKey): String = key.packageDir.replace('/', '.')

  private fun expectedPackageInfoPath(key: SourceKey): String {
    val prefix = key.module?.let { "$it/" } ?: ""
    val packagePrefix = key.packageDir.takeIf { it.isNotEmpty() }?.let { "$it/" } ?: ""
    return "${prefix}src/${key.sourceSet}/java/${packagePrefix}package-info.java"
  }

  private fun isValidPackageInfo(content: String, packageName: String): Boolean {
    val annotated = qualifiedAnnotation.containsMatchIn(content) ||
      (simpleAnnotation.containsMatchIn(content) && importDeclaration.containsMatchIn(content))
    val packageDeclaration = Regex("""\bpackage\s+${Regex.escape(packageName)}\s*;""").containsMatchIn(content)
    return annotated && packageDeclaration
  }
}
