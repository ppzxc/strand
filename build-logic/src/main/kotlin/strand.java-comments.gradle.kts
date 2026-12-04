import CheckJavaComments
val repositoryJavaSources = fileTree(rootDir) {
  include("**/*.java")
  exclude(
    "**/build/**",
    "**/.gradle/**",
    ".git/**",
    "**/generated/**",
    "**/vendor/**",
    "**/third-party/**",
    "**/third_party/**",
  )
}

val checkJavaComments = tasks.register<CheckJavaComments>("checkJavaComments") {
  group = "verification"
  description = "Checks repository Java style, allowed comments and public API Javadoc."
  sourceFiles.from(repositoryJavaSources)
  baseline.set(layout.projectDirectory.file("docs/quality/java-style-baseline.txt"))
  ruleSetFile.set(layout.projectDirectory.file("config/pmd/java-style-ruleset.xml"))
  projectRoot.set(layout.projectDirectory)
}

val verifyPolicyRegistry = tasks.register<VerifyPolicyRegistry>("verifyPolicyRegistry") {
  group = "verification"
  description = "Checks analyzer suppressions against the policy exception registry."
  registry.set(layout.projectDirectory.file("config/policy/policy-exceptions.xml"))
  spotbugsFilter.set(layout.projectDirectory.file("config/spotbugs/exclude-filter.xml"))
  javaSources.from(repositoryJavaSources)
  pmdRuleSets.from(fileTree("config/pmd") { include("*.xml") })
  kotlinSources.from(fileTree(rootDir) {
    include("**/*.kt", "**/*.kts")
    exclude("**/build/**", "**/.gradle/**", ".git/**", "**/generated/**")
  })
  projectRoot.set(layout.projectDirectory)
  today.set(providers.of(UtcPolicyDate::class.java) {})
}

val checkPolicyExceptions = tasks.register("checkPolicyExceptions") {
  group = "verification"
  description = "Checks analyzer suppressions against the policy exception registry."
  dependsOn(verifyPolicyRegistry)
}

tasks.named("check") {
  dependsOn(checkJavaComments)
  dependsOn(checkPolicyExceptions)
}
