REQUIRED_INPUTS = (
    "strand-api/gradle.lockfile",
    "strand-core/gradle.lockfile",
    "strand-nio/gradle.lockfile",
    "strand-netty/gradle.lockfile",
    "strand-conformance/gradle.lockfile",
    "strand-examples/gradle.lockfile",
    "strand-integration-test/gradle.lockfile",
    "strand-benchmark/gradle.lockfile",
    "strand-load/gradle.lockfile",
    "build-logic/gradle.lockfile",
    "gradle/verification-metadata.xml",
    "build/publication-verification/consumers/module/gradle.lockfile",
    "build/publication-verification/consumers/pom/gradle.lockfile",
)


def staged_path(relative):
    return relative.removeprefix("build/")
