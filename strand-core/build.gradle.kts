import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.nullaway.nullaway
import org.gradle.api.GradleException
import org.gradle.api.tasks.PathSensitivity

plugins {
  id("strand.library-conventions")
  `java-test-fixtures`
}

description = "strand: 바이트 인코딩·디코딩 규격의 Java 구현"

dependencies {
  testCompileOnly(libs.errorprone.annotations)
  compileOnly(libs.errorprone.annotations)
  testImplementation(libs.archunit)
  testImplementation(project(":strand-api"))
  testRuntimeOnly(project(":strand-nio"))
  testRuntimeOnly(project(":strand-netty"))
  testCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesApi(project(":strand-api"))
  testFixturesApi(libs.errorprone.annotations)
}

val verifyFrameProperties = tasks.register("verifyFrameProperties") {
  group = "verification"
  description = "Requires all jqwik frame properties to execute without skips."
  dependsOn(tasks.test)
  val reportFile = layout.buildDirectory.file("test-results/test/TEST-io.github.ppzxc.strand.core.internal.FramePropertiesTest.xml")
  val requiredProperties = listOf(
    "applicationRequestAndResponseFramesPreserveTheirFieldsAndPayload",
    "streamInputWaitsForTheRestOfEveryGeneratedTruncatedFrame",
    "unitInputRejectsEveryGeneratedTruncatedFrame",
    "invalidLengthDeclarationsAreRejected",
    "unitInputRejectsLengthThatDoesNotMatchItsBytes",
    "applicationFramesRejectOutOfRangeStreamIds",
    "applicationFramesRejectExtensionsLongerThanTheirBody",
    "applicationFramesRejectExtensionAreasAboveTheProtocolLimit",
    "applicationFramesIgnoreUndefinedFlagStatusAndReservedFields",
  )
  inputs.file(reportFile).withPathSensitivity(PathSensitivity.NONE)
  inputs.property("requiredProperties", requiredProperties)
  doLast {
    val xml = reportFile.get().asFile.readText()
    val missing = requiredProperties.filterNot { property ->
      "name=\"$property\"" in xml
    }
    if (missing.isNotEmpty()) {
      throw GradleException("Required jqwik frame properties are missing: ${missing.joinToString()}")
    }
    if ("<skipped" in xml) {
      throw GradleException("jqwik frame properties must not be skipped")
    }
  }
}

tasks.check {
  dependsOn(verifyFrameProperties)
}

tasks.named<JavaCompile>("compileTestFixturesJava") {
  options.errorprone.nullaway { disable() }
}

(components["java"] as AdhocComponentWithVariants).apply {
  withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesSourcesElements"]) { skip() }
}

tasks.test {
  classpath = files(sourceSets.test.get().output, sourceSets.main.get().output, classpath)
}
