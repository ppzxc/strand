import io.github.ppzxc.gradle.VerifyPublicationTask

plugins {
  base
  id("strand.repository-policy")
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

tasks.check {
  dependsOn(gradle.includedBuild("build-logic").task(":test"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotlessCheck"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotbugsMain"))
  dependsOn(gradle.includedBuild("build-logic").task(":spotbugsTest"))
  dependsOn(verifyPmdReports)
}

tasks.register("runtimeMatrixTest") {
  group = "verification"
  description = "런타임 매트릭스 대상 모듈(core, nio, netty, conformance)의 테스트만 실행한다. -PtestJavaVersion=<N>과 함께 쓴다."
  dependsOn(":strand-core:verifyFrameProperties", ":strand-nio:test", ":strand-netty:test", ":strand-netty:testWithoutCodec", ":strand-conformance:test", ":strand-api:test")
}

val publicationVersion = providers.gradleProperty("version")
val publicationNettyVersion = providers.gradleProperty("nettyVersion")
val gradlewName = if (System.getProperty("os.name").lowercase().contains("win")) "gradlew.bat" else "gradlew"
tasks.register<VerifyPublicationTask>("verifyPublication") {
  group = "verification"
  description = "검증 저장소에 발행한 산출물을 Gradle 메타데이터와 POM, classpath와 modulepath로 확인한다."
  dependsOn(":strand-core:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-api:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-nio:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(":strand-netty:publishAllPublicationsToPublicationVerificationRepository")
  dependsOn(tasks.named("check"))
  strandVersion.set(publicationVersion)
  nettyVersion.set(publicationNettyVersion)
  verificationMetadata.set(layout.projectDirectory.file("gradle/verification-metadata.xml"))
  repositoryDir.set(layout.buildDirectory.dir("publication-verification/repository"))
  gradlewFile.set(layout.projectDirectory.file(gradlewName))
  workDir.set(layout.buildDirectory.dir("publication-verification/run"))
}
