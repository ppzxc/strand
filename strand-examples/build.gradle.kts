plugins {
  id("strand.internal-conventions")
}

val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  implementation(project(":strand-nio"))
  implementation(project(":strand-netty"))
  implementation("io.netty:netty-transport:${nettyVersion.get()}")
  implementation("io.netty:netty-codec-http:${nettyVersion.get()}")
  testImplementation(testFixtures(project(":strand-nio")))
}
