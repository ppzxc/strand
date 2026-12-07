import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PolicyRegistryTaskTest {
  @Test
  fun `review date remains valid through its UTC date and expires the next day`() {
    val fixture = BuildFixture(
      Files.createTempDirectory("policy-review-date").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
    )
    fixture.writeAtRepoRoot(
      "build.gradle.kts",
      """
      plugins {
        base
        id("strand.java-comments")
      }
      tasks.named<VerifyPolicyRegistry>("verifyPolicyRegistry") {
        today.set("2027-02-23")
      }
      """.trimIndent() + "\n",
    )
    fixture.writeAtRepoRoot("config/spotbugs/exclude-filter.xml", "<FindBugsFilter/>\n")
    fixture.writeAtRepoRoot("config/pmd/pmd-java.xml", "<ruleset/>\n")
    fixture.source("Example.java", "@SuppressWarnings(\"unchecked\") class Example {}\n")
    fixture.writeAtRepoRoot(
      "config/policy/policy-exceptions.xml",
      """
      <policyExceptions>
        <entry path="src/main/java/Example.java" member="Example" rule="unchecked" approvedBy="reviewer" reviewBy="2027-02-23">Test approval</entry>
      </policyExceptions>
      """.trimIndent() + "\n",
    )

    assertThat(fixture.run("verifyPolicyRegistry").output).contains("BUILD SUCCESSFUL")

    fixture.writeAtRepoRoot(
      "build.gradle.kts",
      fixture.dir.resolve("build.gradle.kts").readText().replace("2027-02-23", "2027-02-24"),
    )
    assertThat(fixture.fail("verifyPolicyRegistry").output)
      .contains("reviewBy 2027-02-23 has expired")
  }

  @Test
  fun `registry rejects unapproved and orphan suppressions`() {
    val fixture = BuildFixture(
      Files.createTempDirectory("policy-registry").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
    )
    fixture.writeAtRepoRoot(
      "build.gradle.kts",
      """
      plugins {
        base
        id("strand.java-comments")
      }
      """.trimIndent() + "\n",
    )
    fixture.writeAtRepoRoot("config/spotbugs/exclude-filter.xml", "<FindBugsFilter/>\n")
    fixture.writeAtRepoRoot("config/pmd/pmd-java.xml", "<ruleset/>\n")
    fixture.writeAtRepoRoot("config/policy/policy-exceptions.xml", "<policyExceptions/>\n")
    fixture.source("Example.java", "@SuppressWarnings(\"unchecked\") class Example {}\n")

    val missing = fixture.fail("verifyPolicyRegistry")
    assertThat(missing.output).contains("Example unchecked: suppression has no entry")

    val reviewBy = LocalDate.now(ZoneOffset.UTC).plusDays(30)
    fixture.writeAtRepoRoot(
      "config/policy/policy-exceptions.xml",
      """
      <policyExceptions>
        <entry path="src/main/java/Example.java" member="Example" rule="unchecked" approvedBy="reviewer" reviewBy="$reviewBy">Test approval</entry>
      </policyExceptions>
      """.trimIndent() + "\n",
    )
    assertThat(fixture.run("verifyPolicyRegistry").output).contains("BUILD SUCCESSFUL")

    fixture.source("Example.java", "class Example {}\n")
    val orphan = fixture.fail("verifyPolicyRegistry")
    assertThat(orphan.output).contains("orphan entry src/main/java/Example.java Example unchecked")
  }
}
