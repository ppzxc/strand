import io.github.ppzxc.strand.buildlogic.StrandCompatExtension
import io.github.ppzxc.strand.buildlogic.compatBaselineVersion
import io.github.ppzxc.strand.buildlogic.compatHasBaseline
import io.github.ppzxc.strand.buildlogic.compatPatchOnly
import japicmp.cmp.JApiCmpArchive
import japicmp.cmp.JarArchiveComparator
import japicmp.cmp.JarArchiveComparatorOptions
import japicmp.config.Options
import japicmp.filter.JavadocLikePackageFilter
import japicmp.model.AccessModifier
import japicmp.output.stdout.StdoutOutputGenerator
import org.gradle.api.GradleException
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.PathSensitivity

// 기준선 jar 대비 공개 API 호환성. PATCH만 올랐으면 위반 시 실패, MINOR 이상이면 보고만 한다.
plugins {
  `java-library`
  id("strand.compat-baseline")
}

val compat = extensions.getByType<StrandCompatExtension>()
val baselineVersion = compatBaselineVersion()
val patchOnly = compatPatchOnly()

val baselineJar = configurations.create("compatBaselineJar") {
  isCanBeConsumed = false
  isCanBeResolved = true
  isTransitive = false
  description = "호환성 기준선 jar"
}

val artifactName = extensions.getByType<BasePluginExtension>().archivesName

dependencies.addProvider(
  baselineJar.name,
  baselineVersion.zip(artifactName) { version, name -> "${project.group}:$name:$version" },
)

val compatNewVersion = objects.property<String>()
val japicmp = tasks.register("japicmp") {
  group = "verification"
  description = "기준선 jar 대비 ${project.name}의 바이너리·소스 호환성을 비교한다. .internal은 제외한다."
  val hasBaseline = compatHasBaseline()
  dependsOn("compatBaseline")
  onlyIf { hasBaseline.get() }
  val oldArchives: FileCollection = files(baselineJar)
  val newArchives: FileCollection = files(tasks.named("jar"))
  val oldVersion = baselineVersion
  val newVersion = compatNewVersion
  val packageExcludes = listOf("*.internal", "*.internal.*")
  val ignoreMissing = true
  val modifiedOnly = true
  val failOnModification = patchOnly.orElse(false)
  val failOnSourceIncompatibility = patchOnly.orElse(false)
  val txtOutputFile = layout.buildDirectory.file("reports/japicmp/report.txt")
  inputs.files(oldArchives).withPropertyName("oldArchives").withPathSensitivity(PathSensitivity.NAME_ONLY)
  inputs.files(newArchives).withPropertyName("newArchives").withPathSensitivity(PathSensitivity.NAME_ONLY)
  inputs.property("oldVersion", oldVersion).optional(true)
  inputs.property("newVersion", newVersion).optional(true)
  inputs.property("packageExcludes", packageExcludes)
  inputs.property("ignoreMissingClasses", ignoreMissing)
  inputs.property("onlyModified", modifiedOnly)
  inputs.property("failOnModification", failOnModification)
  inputs.property("failOnSourceIncompatibility", failOnSourceIncompatibility)
  outputs.file(txtOutputFile)
  outputs.cacheIf { true }
  doLast {
    val oldFiles = oldArchives.files.sortedBy { it.name }
    val newFiles = newArchives.files.sortedBy { it.name }
    val oldLabel = oldVersion.getOrElse("baseline")
    val newLabel = newVersion.getOrElse("current")
    val checkSource = failOnSourceIncompatibility.get()
    val failOnBreaking = failOnModification.get()
    val reportFile = txtOutputFile.get().asFile
    val oldJars = oldFiles.map { JApiCmpArchive(it, oldLabel) }
    val newJars = newFiles.map { JApiCmpArchive(it, newLabel) }

    val comparatorOptions = JarArchiveComparatorOptions().apply {
      classPathMode = JarArchiveComparatorOptions.ClassPathMode.TWO_SEPARATE_CLASSPATHS
      oldClassPath = oldFiles.map { it.absolutePath }
      newClassPath = newFiles.map { it.absolutePath }
      isIncludeSynthetic = false
      ignoreMissingClasses.isIgnoreAllMissingClasses = ignoreMissing
      packageExcludes.forEach { pattern ->
        filters.excludes.add(JavadocLikePackageFilter(pattern, true))
      }
    }

    val jApiClasses = JarArchiveComparator(comparatorOptions).compare(oldJars, newJars)

    val reportOptions = Options.newDefault().apply {
      setOldArchives(oldJars)
      setNewArchives(newJars)
      setReportOnlyFilename(true)
      isOutputOnlyModifications = modifiedOnly
      isOutputOnlyBinaryIncompatibleModifications = false
      isReportOnlySummary = false
      isIncludeSynthetic = false
      accessModifier = AccessModifier.PUBLIC
    }

    // StdoutOutputGenerator.generate()는 OutputFilter로 AccessModifier.PUBLIC과 onlyModified 필터링을 in-place 적용한다.
    val reportText = StdoutOutputGenerator(reportOptions, jApiClasses).generate()
    reportFile.parentFile.mkdirs()
    reportFile.writeText(reportText, Charsets.UTF_8)

    val broken = jApiClasses.any { !it.isBinaryCompatible || (checkSource && !it.isSourceCompatible) }
    if (failOnBreaking && broken) {
      throw GradleException("Detected incompatible API changes. See ${reportFile.toURI()}")
    }
  }
}

afterEvaluate {
  compatNewVersion.set(project.version.toString())
  repositories.exclusiveContent {
    forRepository {
      when (val repo = compat.baselineRepository.get()) {
        "central" -> repositories.mavenCentral()
        "mavenLocal" -> repositories.mavenLocal()
        else -> repositories.maven { url = uri(repo) }
      }
    }
    filter { includeModule(project.group.toString(), artifactName.get()) }
  }
}

tasks.named("check") {
  dependsOn(japicmp)
}
