import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
  id("strand.internal-conventions")
  id("me.champeau.jmh")
}

private val jmhToolVersion = extensions.getByType<VersionCatalogsExtension>()
  .named("libs")
  .findVersion("jmh")
  .orElseThrow { IllegalStateException("libs 카탈로그에 버전 'jmh'가 없다") }
  .requiredVersion

jmh {
  jmhVersion = jmhToolVersion
  fork = 1
  warmup = "1s"
  warmupIterations = 3
  timeOnIteration = "2s"
  iterations = 5
  benchmarkMode = listOf("avgt")
  timeUnit = "ms"
  resultFormat = "JSON"
  providers.gradleProperty("jmhIncludes").orNull?.let { includes = listOf(it) }
}

tasks.check {
  dependsOn(tasks.named("jmhClasses"))
}
