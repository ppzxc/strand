plugins {
  id("strand.benchmark-conventions")
}

dependencies {
  jmh(project(":strand-core"))
  jmhCompileOnly(project(":strand-api"))
  jmhCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
}
