import org.gradle.api.tasks.testing.Test

plugins {
  id("strand.load-conventions")
}

val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  testImplementation(libs.archunit)
  implementation(project(":strand-nio"))
  implementation(project(":strand-netty"))
  implementation("io.netty:netty-transport:${nettyVersion.get()}")
  implementation("io.netty:netty-codec-http:${nettyVersion.get()}")
  implementation(libs.hdrhistogram)
  implementation(libs.gson)
}

application {
  mainClass = "io.github.ppzxc.strand.load.LoadCli"
}

tasks.withType<Test>().configureEach {
  jvmArgs("-Xmx512m")
}
