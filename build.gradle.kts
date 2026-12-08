import org.gradle.process.CommandLineArgumentProvider
import org.gradle.api.tasks.Input

plugins {
  base
  id("strand.java-comments")
}

allprojects {
  dependencyLocking { lockAllConfigurations() }
}

val verifyPmdReports = tasks.register("verifyPmdReports") {
  group = "verification"
  dependsOn(gradle.includedBuild("build-logic").task(":verifyPmdReports"))
}
val pmdConventions = file("config/pmd/pmd.gradle")
subprojects {
  pluginManager.withPlugin("java") {
    apply(from = pmdConventions)
    val projectPmdReports = tasks.named("verifyPmdReports")
    verifyPmdReports.configure { dependsOn(projectPmdReports) }
  }
}

// build-logic의 TestKit 기능 테스트(호환성 검사, 의존성 0 검사)를 루트 check에 묶는다. JDK 25에서만 돌고 런타임 매트릭스에는 넣지 않는다.
tasks.check {
  dependsOn(gradle.includedBuild("build-logic").task(":test"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotlessCheck"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotbugsMain"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotbugsTest"))
  dependsOn(verifyPmdReports)
}

// 런타임 매트릭스(CI의 JDK 8/11/17/21/25)가 실행할 테스트 모음. 모듈을 추가할 때 여기만 고친다.
// examples(release 11)와 build-logic은 일부러 뺀다.
tasks.register("runtimeMatrixTest") {
  group = "verification"
  description = "런타임 매트릭스 대상 모듈(core, nio, netty, conformance)의 테스트만 실행한다. -PtestJavaVersion=<N>과 함께 쓴다."
  dependsOn(":strand-core:verifyFrameProperties", ":strand-nio:test", ":strand-netty:test", ":strand-netty:testWithoutCodec", ":strand-conformance:test", ":strand-api:test")
}

// 발행 검증은 임시 Maven 저장소를 사용하고, version을 태스크 실행 시점에 넘긴다.
class VersionArg(@get:Input val version: Provider<String>) : CommandLineArgumentProvider {
  override fun asArguments() = listOf(version.get())
}

val publicationVersion = providers.gradleProperty("version")
tasks.register<Exec>("verifyPublication") {
  group = "verification"
  description = "검증 저장소에 발행한 산출물을 Gradle 메타데이터와 POM, classpath와 modulepath로 확인한다."
  dependsOn(":strand-core:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-api:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-nio:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-netty:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(tasks.named("check"))
  workingDir = layout.projectDirectory.asFile
  executable = layout.projectDirectory.file(".github/scripts/verify-publication.sh").asFile.path
  argumentProviders.add(VersionArg(publicationVersion))
}
