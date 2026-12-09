import net.ltgt.gradle.errorprone.errorprone

plugins {
  id("strand.library-conventions")
}

description = "strand: strand-core 규격을 Netty 채널 위에서 주고받는 Netty 전송 구현"

val nettyCompileVersion = providers.gradleProperty("nettyVersion").get()
val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  testCompileOnly(libs.errorprone.annotations)
  api(project(":strand-core"))
  api(project(":strand-api"))
  compileOnlyApi("io.netty:netty-transport:$nettyCompileVersion")
  compileOnly(libs.errorprone.annotations)
  compileOnly("io.netty:netty-codec-http:$nettyCompileVersion")
  compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testImplementation(testFixtures(project(":strand-core")))
  testImplementation("io.netty:netty-transport:${nettyVersion.get()}")
  testImplementation("io.netty:netty-codec-http:${nettyVersion.get()}")
}

tasks.test {
  systemProperty("strand.nettyVersion", nettyVersion.get())
}

val testWithoutCodec = tasks.register<Test>("testWithoutCodec") {
  group = "verification"
  description = "netty-codec-http 없이 TCP 동작과 WebSocket 선택 오류를 확인한다."
  testClassesDirs = sourceSets.test.get().output.classesDirs
  classpath = sourceSets.test.get().runtimeClasspath.filter { !it.name.startsWith("netty-codec-http") }
  useJUnitPlatform()
  filter { includeTestsMatching("*NoCodecTest") }
  systemProperty("strand.nettyVersion", nettyVersion.get())
  providers.gradleProperty("testJavaVersion").orNull?.let { version ->
    systemProperty("strand.expectedJavaVersion", version)
    testLogging.showStandardStreams = true
    javaLauncher = javaToolchains.launcherFor {
      languageVersion = JavaLanguageVersion.of(version.toInt())
    }
  }
}

tasks.test {
  filter { excludeTestsMatching("*NoCodecTest") }
}

tasks.check {
  dependsOn(testWithoutCodec)
}
