import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.nullaway.nullaway

plugins {
  id("strand.library-conventions")
  `java-test-fixtures`
}

description = "strand: strand-core 규격을 TCP 위에서 주고받는 NIO 전송 구현"

dependencies {
  testCompileOnly(libs.errorprone.annotations)
  testFixturesCompileOnly(libs.errorprone.annotations)
  api(project(":strand-core"))
  api(project(":strand-api"))
  compileOnly(libs.errorprone.annotations)
  testFixturesApi(project(":strand-core"))
  testFixturesApi("com.github.spotbugs:spotbugs-annotations:4.10.5")
  compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesCompileOnly(libs.jspecify)
  testFixturesApi(platform(libs.junit.bom))
  testFixturesApi(libs.junit.jupiter)
  testFixturesApi(libs.assertj.core)
}

tasks.named<JavaCompile>("compileTestFixturesJava") {
  options.errorprone.nullaway { disable() }
}

(components["java"] as AdhocComponentWithVariants).apply {
  withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesSourcesElements"]) { skip() }
}
