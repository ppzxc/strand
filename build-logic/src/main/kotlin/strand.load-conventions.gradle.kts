import net.ltgt.gradle.errorprone.errorprone

plugins {
  id("strand.internal-conventions")
  application
}

tasks.withType<JavaCompile>().configureEach {
  options.release.set(java.toolchain.languageVersion.map { it.asInt() })
  options.errorprone.errorproneArgs.add("-Xep:Java8ApiChecker:OFF")
}
