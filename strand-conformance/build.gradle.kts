plugins {
  id("strand.internal-conventions")
  id("strand.vector-compat-conventions")
}

val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  testCompileOnly(libs.errorprone.annotations)
  testImplementation(project(":strand-core"))
  testImplementation(project(":strand-netty"))
  testImplementation("io.netty:netty-transport:${nettyVersion.get()}")
  testImplementation("io.netty:netty-codec-http:${nettyVersion.get()}")
  testImplementation(testFixtures(project(":strand-core")))
  testImplementation(testFixtures(project(":strand-nio")))
  testImplementation(libs.gson)
}

sourceSets.test {
  resources.srcDir("vectors")
}

tasks.test {
  inputs.file(rootProject.layout.projectDirectory.file("docs/specification/STRAND_SPECIFICATION.md"))
  inputs.file(rootProject.layout.projectDirectory.file("docs/specification/STRAND_CONFORMANCE_VECTORS.md"))
  inputs.file(rootProject.layout.projectDirectory.file("gradle.properties"))
  systemProperty("strand.conformance.vectors.dir", layout.projectDirectory.dir("vectors").asFile.absolutePath)
  systemProperty(
    "strand.conformance.execution.path",
    System.getProperty("strand.conformance.execution.path", "integrated"),
  )
  systemProperty(
    "strand.conformance.spec.file",
    rootProject.layout.projectDirectory.file("docs/specification/STRAND_SPECIFICATION.md").asFile.absolutePath,
  )
}
