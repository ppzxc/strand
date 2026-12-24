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
  val reportFiles = listOf("FrameRoundTripProperties", "FrameRejectionProperties", "FrameAcceptanceProperties").map { name ->
    layout.buildDirectory.file("test-results/test/TEST-io.github.ppzxc.strand.core.internal.$name.xml")
  }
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
  inputs.files(reportFiles).withPathSensitivity(PathSensitivity.NONE)
  inputs.property("requiredProperties", requiredProperties)
  doLast {
    val xml = reportFiles.joinToString("") { it.get().asFile.readText() }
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

// 엔드포인트 구동 도구(EndpointDriver)를 core 테스트, netty 테스트, 적합성 러너가 함께 쓰도록 test fixtures로 낸다.
// test fixtures도 test 코드와 같은 NullAway 정책을 따른다.

// test fixtures는 발행하지 않는다. java-test-fixtures가 java 컴포넌트에 붙이는 변형을 빼지 않으면 POM과 Gradle module metadata에
// fixtures가 optional로 새어 나간다.
(components["java"] as AdhocComponentWithVariants).apply {
  withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesSourcesElements"]) { skip() }
}

// java-test-fixtures를 켜면 테스트 클래스패스에 main이 클래스 디렉터리가 아니라 jar로 들어온다. 클래스 디렉터리에서 core를 읽는 테스트
// (CoreKnowsNoUsageEnvironmentTest, StrandVersionManifestTest)가 전과 같이 동작하도록 main 클래스 디렉터리를 jar보다 앞에 둔다.
tasks.test {
  classpath = files(sourceSets.test.get().output, sourceSets.main.get().output, classpath)
}
