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

val japicmp = tasks.register<JapicmpCheckTask>("japicmp") {
  group = "verification"
  description = "기준선 jar 대비 ${project.name}의 바이너리·소스 호환성을 비교한다. .internal은 제외한다."
  val hasBaseline = compatHasBaseline()
  dependsOn("compatBaseline")
  onlyIf { hasBaseline.get() }
  oldArchives.from(baselineJar)
  newArchives.from(tasks.named("jar"))
  oldVersion.set(baselineVersion)
  packageExcludes.addAll("*.internal", "*.internal.*")
  ignoreMissingClasses.set(true)
  onlyModified.set(true)
  failOnModification.set(patchOnly.orElse(false))
  failOnSourceIncompatibility.set(patchOnly.orElse(false))
  txtOutputFile.set(layout.buildDirectory.file("reports/japicmp/report.txt"))
}

afterEvaluate {
  japicmp.configure {
    newVersion.set(project.version.toString())
  }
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
