plugins {
  id("strand.internal-conventions")
}

val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  testCompileOnly(libs.errorprone.annotations)
  testImplementation(project(":strand-nio"))
  testImplementation(testFixtures(project(":strand-core")))
  testImplementation(testFixtures(project(":strand-nio")))
  testImplementation(project(":strand-netty"))
  testImplementation("io.netty:netty-transport:${nettyVersion.get()}")
}

tasks.test {
  systemProperty("strand.nettyVersion", nettyVersion.get())
}
