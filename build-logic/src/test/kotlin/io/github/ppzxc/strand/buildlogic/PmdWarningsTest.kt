package io.github.ppzxc.strand.buildlogic

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

class PmdWarningsTest {
  @Test
  fun `check fails on a built-in PMD violation and keeps the report`() {
    val fixture = fixture()
    fixture.source("Sample.java", "class Sample { void unused() { int value = 42; } }\n")

    val result = fixture.fail("check")

    assertThat(result.task(":pmdMain")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    val report = File(fixture.dir, "build/reports/pmd/main.xml")
    assertThat(report).exists()
    assertThat(report.readText())
      .contains("version=\"7.30.0\"", "Sample.java\"", "beginline=\"1\"", "rule=\"UnusedLocalVariable\"")
  }

  @Test
  fun `check passes when the sources have no PMD violation`() {
    val fixture = fixture()
    fixture.source(
      "p/Clean.java",
      "package p;\n\npublic final class Clean {\n  private final int amount;\n\n  public Clean(final int amount) {\n    this.amount = amount;\n  }\n\n  public int value() {\n    return amount;\n  }\n}\n",
    )

    val result = fixture.report("pmdMain")

    assertThat(File(fixture.dir, "build/reports/pmd/main.xml").readText()).doesNotContain("<violation")
    assertThat(result.task(":pmdMain")!!.outcome).isEqualTo(TaskOutcome.SUCCESS)
  }

  @Test
  fun `OnlyOneReturn allows leading guard exits and rejects later exits`() {
    val fixture = fixture()
    fixture.source(
      "Sample.java",
      """class Sample {
        |  int guardExit(int value) {
        |    if (value < 0) { return -1; }
        |    return value;
        |  }
        |  int laterExit(int value) {
        |    value++;
        |    if (value == 0) { return 0; }
        |    return value;
        |  }
        |}
        |""".trimMargin(),
    )

    fixture.report("pmdMain")

    val report = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
      .newDocumentBuilder()
      .parse(File(fixture.dir, "build/reports/pmd/main.xml"))
    val violations = report.getElementsByTagNameNS("http://pmd.sourceforge.net/report/2.0.0", "violation")
    val methods = (0 until violations.length)
      .map { violations.item(it) }
      .filter { it.attributes.getNamedItem("rule").nodeValue == "OnlyOneReturn" }
      .map { it.attributes.getNamedItem("method").nodeValue }

    assertThat(methods).containsExactly("laterExit")
  }

  @Test
  fun `AtLeastOneConstructor is excluded only from test source sets`() {
    val fixture = fixture("plugins.apply(\"java-test-fixtures\")")
    fixture.source(
      "MainSample.java",
      "class MainSample { void unused() { int value = 42; } } class ExplicitEmptyConstructor { ExplicitEmptyConstructor() {} }\n",
    )
    fixture.write(
      "src/test/java/TestSample.java",
      "class TestSample { void unused() { int value = 42; } } class ExplicitEmptyTestConstructor { ExplicitEmptyTestConstructor() {} }\n",
    )
    fixture.write(
      "src/testFixtures/java/FixtureSample.java",
      "class FixtureSample { void unused() { int value = 42; } } class ExplicitEmptyFixtureConstructor { ExplicitEmptyFixtureConstructor() {} }\n",
    )

    val result = fixture.report("pmdMain", "pmdTest", "pmdTestFixtures")

    val mainReport = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    val testReport = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    val fixtureReport = File(fixture.dir, "build/reports/pmd/testFixtures.xml").readText()
    assertThat(mainReport)
      .contains("rule=\"UnnecessaryConstructor\"")
      .contains("rule=\"AtLeastOneConstructor\"")
    assertThat(testReport)
      .contains("rule=\"UnusedLocalVariable\"", "rule=\"UnnecessaryConstructor\"")
      .doesNotContain("rule=\"AtLeastOneConstructor\"")
    assertThat(fixtureReport)
      .contains("rule=\"UnusedLocalVariable\"", "rule=\"UnnecessaryConstructor\"")
      .doesNotContain("rule=\"AtLeastOneConstructor\"")
    assertThat(result.output).doesNotContain("did not match any rule in ruleset")
  }

  @Test
  fun `AtLeastOneConstructor is excluded only from JMH source sets`() {
    val fixture = fixture("sourceSets { create(\"jmh\") }")
    fixture.write(
      "src/jmh/java/p/Benchmark.java",
      "package p; class Benchmark { private int unused; }\n",
    )

    fixture.report("pmdJmh")

    val report = File(fixture.dir, "build/reports/pmd/jmh.xml").readText()
    assertThat(report)
      .contains("rule=\"UnusedPrivateField\"")
      .doesNotContain("rule=\"AtLeastOneConstructor\"")
  }

  @Test
  fun `AtLeastOneConstructor keeps exact exceptions and rejects removed rule classes`() {
    val fixture = fixture()
    fixture.source(
      "io/github/ppzxc/strand/quality/HandlerFailureFormatRule.java",
      "package io.github.ppzxc.strand.quality; class HandlerFailureFormatRule {}\n",
    )
    fixture.source(
      "io/github/ppzxc/strand/core/internal/Outbox.java",
      "package io.github.ppzxc.strand.core.internal; class Outbox {}\n",
    )
    fixture.source("sample/Sample.java", "package sample; class Sample {}\n")

    fixture.report("pmdMain")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report)
      .contains("class=\"HandlerFailureFormatRule\"", "class=\"Sample\"")
      .doesNotContain("class=\"Outbox\"")
  }

  @Test
  fun `LooseCoupling stays active outside the exact NullnessImportRule exception`() {
    val fixture = fixture()
    fixture.source(
      "sample/Sample.java",
      "package sample; import java.util.ArrayList; class Sample { private final ArrayList<String> values = new ArrayList<>(); }\n",
    )

    fixture.report("pmdMain")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report)
      .contains("rule=\"LooseCoupling\"", "class=\"Sample\"")
  }

  @Test
  fun `PMD keeps final checks and delegates API documentation to the custom comment gate`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      """package p;
        |class Sample {
        |  interface Internal { void callback(); }
        |  String packageMethod(String input) { String suffix = "x"; return input + suffix; }
        |  public String publicMethod(String input) { String suffix = "y"; return input + suffix; }
        |}
        |""".trimMargin(),
    )

    fixture.report("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report)
      .contains("rule=\"LocalVariableCouldBeFinal\"", "rule=\"MethodArgumentCouldBeFinal\"")
      .doesNotContain("rule=\"CommentDefaultAccessModifier\"", "rule=\"CommentRequired\"")
  }

  @Test
  fun `PMD ignores J2EE thread prohibition and keeps other multithreading checks`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      "package p; class Sample { private volatile boolean running; void start() { new Thread(() -> running = true).start(); } }\n",
    )
    fixture.write(
      "src/test/java/p/TestSample.java",
      "package p; class TestSample { private volatile boolean running; void start() { new Thread(() -> running = true).start(); } }\n",
    )

    fixture.report("pmdMain", "pmdTest")

    val reports = listOf("main", "test").map { sourceSet ->
      File(fixture.dir, "build/reports/pmd/$sourceSet.xml").readText()
    }
    reports.forEach { report ->
      assertThat(report)
        .contains("rule=\"AvoidUsingVolatile\"")
        .doesNotContain("rule=\"DoNotUseThreads\"")
    }
  }

  @Test
  fun `LoosePackageCoupling is enforced on main sources and excluded from test source sets`() {
    val fixture = fixture("plugins.apply(\"java-test-fixtures\")")
    fixture.source(
      "io/github/ppzxc/strand/nio/internal/InternalSample.java",
      "package io.github.ppzxc.strand.nio.internal;\n\npublic final class InternalSample {\n  private final int value;\n\n  public InternalSample(final int value) {\n    this.value = value;\n  }\n\n  public int value() {\n    return value;\n  }\n}\n",
    )
    fixture.source(
      "sample/MainSample.java",
      "package sample;\n\nimport io.github.ppzxc.strand.nio.internal.InternalSample;\n\npublic final class MainSample {\n  private final InternalSample sample;\n\n  public MainSample(final InternalSample sample) {\n    this.sample = sample;\n  }\n\n  public int value() {\n    return sample.value();\n  }\n}\n",
    )
    fixture.write(
      "src/test/java/sample/TestSample.java",
      "package sample;\n\nimport io.github.ppzxc.strand.nio.internal.InternalSample;\n\nclass TestSample {\n  int value() {\n    return new InternalSample(1).value();\n  }\n}\n",
    )
    fixture.write(
      "src/testFixtures/java/sample/FixtureSample.java",
      "package sample;\n\nimport io.github.ppzxc.strand.nio.internal.InternalSample;\n\nfinal class FixtureSample {\n  int value() {\n    return new InternalSample(1).value();\n  }\n}\n",
    )

    val result = fixture.report("pmdMain", "pmdTest", "pmdTestFixtures", "--continue")

    val mainReport = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    val testReport = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    val fixtureReport = File(fixture.dir, "build/reports/pmd/testFixtures.xml").readText()
    assertThat(mainReport)
      .contains("rule=\"LoosePackageCoupling\"", "MainSample")
    assertThat(testReport).doesNotContain("rule=\"LoosePackageCoupling\"")
    assertThat(fixtureReport).doesNotContain("rule=\"LoosePackageCoupling\"")
    assertThat(result.output).doesNotContain("did not match any rule in ruleset")
  }

  @Test
  fun `PMD accepts resources transferred to the shared test registry`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/core/OwnedResource.java",
      "package io.github.ppzxc.strand.core; final class OwnedResource implements AutoCloseable { private boolean closed; @Override public void close() { closed = true; } int value() { return closed ? 1 : 0; } }\n",
    )
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/core/TrackedResources.java",
      "package io.github.ppzxc.strand.core; final class TrackedResources implements AutoCloseable { private final java.util.List<OwnedResource> owned = new java.util.ArrayList<>(); OwnedResource track(final OwnedResource value) { owned.add(value); return value; } @Override public void close() { owned.forEach(OwnedResource::close); } }\n",
    )
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/core/Sample.java",
      "package io.github.ppzxc.strand.core; class Sample { void use() { try (TrackedResources resources = new TrackedResources()) { final OwnedResource resource = resources.track(new OwnedResource()); if (resource.value() < 0) { throw new IllegalStateException(); } } } }\n",
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).doesNotContain("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD accepts resources owned by their parent fixture`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/test/integration/TcpServer.java",
      """package io.github.ppzxc.strand.test.integration;
        |final class Peer implements AutoCloseable { void use() {} public void close() {} }
        |final class TcpServer implements AutoCloseable { Peer awaitPeer() { return new Peer(); } public void close() {} }
        |""".trimMargin(),
    )
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/test/integration/ResourceOwner.java",
      """package io.github.ppzxc.strand.test.integration;
        |class ResourceOwner { void use() throws Exception { try (final TcpServer server = new TcpServer()) { final Peer peer = server.awaitPeer(); peer.use(); } } }
        |""".trimMargin(),
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).doesNotContain("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD accepts wire passages owned by their peer`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/test/integration/WirePeer.java",
      """package io.github.ppzxc.strand.test.integration;
        |final class Passage implements AutoCloseable { void use() {} public void close() {} }
        |final class WirePeer implements AutoCloseable { Passage passage() { return new Passage(); } public void close() {} }
        |""".trimMargin(),
    )
    fixture.write(
      "src/test/java/io/github/ppzxc/strand/test/integration/PassageObserver.java",
      """package io.github.ppzxc.strand.test.integration;
        |class PassageObserver { void use() throws Exception { try (final WirePeer peer = new WirePeer()) { final Passage passage = peer.passage(); passage.use(); } } }
        |""".trimMargin(),
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).doesNotContain("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD still reports unowned resources in test sources`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/p/LeakSample.java",
      """package p;
        |import java.io.FileInputStream;
        |class LeakSample {
        |  void use() throws Exception {
        |    final FileInputStream input = new FileInputStream("missing");
        |    input.read();
        |  }
        |}
        |""".trimMargin(),
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).contains("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD test ruleset still fails on non-excluded violations`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/p/Sample.java",
      """package p;
        |class Sample {
        |  void unused() {
        |    int value = 42;
        |  }
        |}
        |""".trimMargin(),
    )

    val result = fixture.fail("pmdTest")

    assertThat(result.task(":pmdTest")!!.outcome).isEqualTo(TaskOutcome.FAILED)
    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).contains("rule=\"UnusedLocalVariable\"")
  }

  @Test
  fun `PMD accepts socket streams owned by their socket`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/p/SocketSample.java",
      """package p;
        |import java.io.InputStream;
        |import java.io.OutputStream;
        |import java.net.Socket;
        |class SocketSample {
        |  void use() throws Exception {
        |    try (final Socket socket = new Socket()) {
        |      final InputStream input = socket.getInputStream();
        |      final OutputStream output = socket.getOutputStream();
        |      input.read();
        |      output.write(1);
        |    }
        |  }
        |}
        |""".trimMargin(),
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).doesNotContain("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD accepts ExecutorService shutdown on Java 8 targets`() {
    val fixture = fixture()
    fixture.write(
      "src/test/java/p/ExecutorSample.java",
      """package p;
        |import java.util.concurrent.ExecutorService;
        |import java.util.concurrent.Executors;
        |class ExecutorSample {
        |  void use() {
        |    final ExecutorService executor = Executors.newSingleThreadExecutor();
        |    try {
        |      executor.execute(() -> {});
        |    } finally {
        |      executor.shutdownNow();
        |    }
        |  }
        |}
        |""".trimMargin(),
    )

    fixture.report("pmdTest")

    val report = File(fixture.dir, "build/reports/pmd/test.xml").readText()
    assertThat(report).doesNotContain("rule=\"CloseResource\"")
  }

  @Test
  fun `PMD does not require comments on empty method bodies`() {
    val fixture = fixture()
    fixture.source("p/Sample.java", "package p; class Sample { void noop() {} }\n")

    fixture.report("pmdMain")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).doesNotContain("rule=\"UncommentedEmptyMethodBody\"")
  }

  @Test
  fun `PMD keeps empty catch block violation for non ignored exceptions`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      "package p; class Sample { void run() { try { throw new IllegalStateException(); } catch (IllegalStateException failure) {} } }\n",
    )

    fixture.report("pmdMain")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).contains("rule=\"EmptyCatchBlock\"")
  }

  @Test
  fun `PMD accepts catch bodies that acknowledge ignored failures`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      "package p; class Sample { void run() { try { throw new IllegalStateException(); } catch (IllegalStateException ignored) { acknowledge(); } } static void acknowledge() {} }\n",
    )

    fixture.report("pmdMain")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).doesNotContain("rule=\"EmptyCatchBlock\"")
  }

  @Test
  fun `PMD does not require block-leading locals without initialization`() {
    val fixture = fixture()
    fixture.source("Sample.java", "class Sample { int value() { int result = 42; return result; } }\n")

    fixture.report("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).doesNotContain("rule=\"LocalVariableDeclarationShouldBeAtStartOfBlock\"")
  }

  @Test
  fun `AvoidDuplicateLiterals skips annotation metadata but checks code literals`() {
    val fixture = fixture()
    fixture.source(
      "p/Sample.java",
      """package p;
        |@interface Marker { String value(); }
        |@Marker("metadata") class First {}
        |@Marker("metadata") class Second {}
        |@Marker("metadata") class Third {}
        |@Marker("metadata") class Fourth {}
        |class Sample {
        |  String first() { return "runtime"; }
        |  String second() { return "runtime"; }
        |  String third() { return "runtime"; }
        |  String fourth() { return "runtime"; }
        |}
        |""".trimMargin(),
    )

    fixture.report("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    val duplicates = report.lineSequence().filter { "rule=\"AvoidDuplicateLiterals\"" in it }.toList()
    assertThat(duplicates).hasSize(1)
    assertThat(duplicates.single()).contains("class=\"Sample\"")
  }

  @Test
  fun `check fails when a nonempty source set has no PMD report`() {
    val fixture = fixture()
    fixture.source("Sample.java", "class Sample {}\n")

    val result = fixture.fail("check", "-x", "pmdMain")

    assertThat(result.output).contains("Missing PMD report", "main.xml")
  }

  @Test
  fun `check fails when PMD cannot analyze a Java file`() {
    val fixture = fixture("tasks.compileJava { enabled = false }")
    fixture.source("Broken.java", "class Broken { this is not valid Java }\n")

    val result = fixture.fail("check")

    assertThat(result.output).contains("PMD analysis failed", "Broken.java")
  }

  @Test
  fun `check excludes generated and external Java sources from PMD`() {
    val external = Files.createTempDirectory("pmd-external").toFile()
    File(external, "External.java").writeText("class External { void unused() { int value = 42; } }\n")
    val fixture = fixture(
      """sourceSets.main { java.srcDirs("build/generated", "${external.invariantSeparatorsPath}") }""",
    )
    fixture.source("Sample.java", "class Sample { void unused() { int value = 42; } }\n")
    fixture.write("build/generated/Generated.java", "class Generated { void unused() { int value = 42; } }\n")

    fixture.report("check")

    val report = File(fixture.dir, "build/reports/pmd/main.xml").readText()
    assertThat(report).contains("Sample.java").doesNotContain("Generated.java", "External.java")
  }

  private fun fixture(extra: String = ""): BuildFixture {
    val fixture = BuildFixture(
      Files.createTempDirectory("pmd-warnings").toFile(),
      "java",
      usesCompatExtension = false,
      gitRepository = false,
    )
    fixture.buildScript("1", "${fixture.pmdApplyScript()}\n$extra")
    return fixture
  }
}
