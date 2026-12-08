import japicmp.cmp.JApiCmpArchive
import japicmp.cmp.JarArchiveComparator
import japicmp.cmp.JarArchiveComparatorOptions
import japicmp.config.Options
import japicmp.filter.JavadocLikePackageFilter
import japicmp.model.AccessModifier
import japicmp.output.stdout.StdoutOutputGenerator
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** `japicmp` 코어를 직접 호출해 기준선 JAR과 현재 JAR의 바이너리·소스 호환성을 비교한다. */
@CacheableTask
abstract class JapicmpCheckTask : DefaultTask() {
  @get:InputFiles
  @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val oldArchives: ConfigurableFileCollection

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val newArchives: ConfigurableFileCollection

  @get:Input
  @get:Optional
  abstract val oldVersion: Property<String>

  @get:Input
  @get:Optional
  abstract val newVersion: Property<String>

  @get:Input
  abstract val packageExcludes: ListProperty<String>

  @get:Input
  abstract val ignoreMissingClasses: Property<Boolean>

  @get:Input
  abstract val onlyModified: Property<Boolean>

  @get:Input
  abstract val failOnModification: Property<Boolean>

  @get:Input
  abstract val failOnSourceIncompatibility: Property<Boolean>

  @get:OutputFile
  abstract val txtOutputFile: RegularFileProperty

  @TaskAction
  fun check() {
    val oldFiles = oldArchives.files.sortedBy { it.name }
    val newFiles = newArchives.files.sortedBy { it.name }
    val oldLabel = oldVersion.getOrElse("baseline")
    val newLabel = newVersion.getOrElse("current")
    val ignoreMissing = ignoreMissingClasses.get()
    val excludedPackages = packageExcludes.get()
    val modifiedOnly = onlyModified.get()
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
      excludedPackages.forEach { pattern ->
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
