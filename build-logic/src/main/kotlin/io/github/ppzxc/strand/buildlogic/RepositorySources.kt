package io.github.ppzxc.strand.buildlogic

import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileTree

/**
 * Returns a file tree of all Java source files in the repository, excluding build artifacts,
 * generated code, and third-party/vendor directories.
 */
fun Project.repositoryJavaSources(): ConfigurableFileTree = fileTree(rootDir) {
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
