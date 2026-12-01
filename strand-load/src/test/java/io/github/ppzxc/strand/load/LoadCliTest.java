package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.assertj.core.data.Offset;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.GodClass", "PMD.TooManyMethods"})
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit 5 constructs this package-private test class through its implicit no-argument constructor; an explicit empty constructor adds no behavior.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
@PolicyException(
        rule = "PMD.GodClass",
        reason =
                "This test class keeps the load CLI integration matrix and shared process fixture together; splitting it would duplicate the harness.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.TooManyMethods",
        reason =
                "This test class keeps related load CLI scenarios beside one shared process fixture; its method count reflects that contract coverage.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class LoadCliTest {
    private static final String SERVER_ROLE = "server";

    @TempDir
    Path dir;

    private record Outcome(int exit, String out, String err) {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Outcome run(final String... args) {
        final List<String> all = new ArrayList<>(Arrays.asList(args));
        if (all.contains("--tls-on")) {
            all.remove("--tls-on");
        } else {
            all.add("--plaintext");
        }
        return execute(all.toArray(new String[0]));
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Outcome runTls(final String... args) {
        final List<String> all = new ArrayList<>(Arrays.asList(args));
        all.add("--tls-on");
        return run(all.toArray(new String[0]));
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Outcome execute(final String... args) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final int exit = LoadCli.execute(
                Arrays.asList(args),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Outcome(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static JsonObject readResult(final Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private static JsonObject firstRun(final JsonObject json) {
        return json.getAsJsonArray("runs").get(0).getAsJsonObject();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "empty", "not-a-number", "zero", "too-large"})
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void invalidLoadgenPortIsReportedAsConfigurationError(final String invalidPort) {
        final String[] args = Objects.equals(invalidPort, "missing")
                ? new String[] {"loadgen"}
                : Objects.equals(invalidPort, "empty")
                        ? new String[] {"loadgen", "--port"}
                        : new String[] {
                            "loadgen",
                            "--port",
                            Objects.equals(invalidPort, "not-a-number")
                                    ? "abc"
                                    : Objects.equals(invalidPort, "zero") ? "0" : "65536"
                        };

        final Outcome outcome = execute(args);

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("설정 오류", "--port");
    }

    @Test
    void serverPortWithoutValueReturnsConfigurationExitCode() {
        assertThat(execute("server", "--port").exit).isEqualTo(2);
    }

    @Test
    void serverPortWithoutValueReportsConfigurationError() {
        assertThat(execute(SERVER_ROLE, "--port").err).contains("설정 오류", "--port");
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void smokeRunEndsWithoutErrorsAndRecordsTheServerTransport(final String transport)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run(
                "run",
                "--transport",
                transport,
                "--connections",
                "1",
                "--body-bytes",
                "64",
                "--warmup",
                "500ms",
                "--measure",
                "1500ms",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        assertThat(json.get("schemaVersion").getAsInt()).isEqualTo(1);
        assertThat(json.get("status").getAsString()).isEqualTo("OK");
        final JsonObject metadata = json.getAsJsonObject("metadata");
        assertThat(metadata.get("jdk").getAsString()).isNotBlank();
        assertThat(metadata.get("os").getAsString()).isNotBlank();
        assertThat(metadata.get("cores").getAsInt()).isPositive();
        assertThat(metadata.has("gitSha")).isTrue();
        final JsonObject config = metadata.getAsJsonObject("config");
        assertThat(config.get("transport").getAsString()).isEqualTo(transport);

        assertThat(config.get("loadgenTransport").getAsString()).isEqualTo("nio");
        assertThat(config.get("connections").getAsInt()).isEqualTo(1);
        assertThat(config.get("bodyBytes").getAsInt()).isEqualTo(64);
        assertThat(config.get("loadModel").getAsString()).isEqualTo("closed-loop");
        assertThat(config.get("tls").getAsBoolean()).isFalse();

        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        final long requests = measurement.get("requests").getAsLong();
        assertThat(requests).isPositive();
        assertThat(measurement.get("responses").getAsLong()).isEqualTo(requests);
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("unknown").getAsLong()).isZero();
        assertThat(measurement.get("throughputPerSecond").getAsDouble()).isPositive();
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void processesAreGoneAfterTheRun()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run(
                "run", "--warmup", "200ms", "--measure", "500ms", "--repetitions", "1", "--output", result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject processes = firstRun(readResult(result)).getAsJsonObject("processes");
        for (final String role : new String[] {SERVER_ROLE, "loadgen"}) {
            final long pid = processes.get(role).getAsLong();
            assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive))
                    .as(role + " pid " + pid)
                    .isEmpty();
        }
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void invalidConfigurationFailsBeforeAnyProcessStarts() {
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run("run", "--connections", "0", "--output", result.toString());

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--connections");
        assertThat(result).doesNotExist();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void unknownTransportFailsWithAClearMessage() {
        final Outcome outcome = run("run", "--transport", "carrier-pigeon");

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--transport").contains("carrier-pigeon");
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void unknownOptionFailsWithAClearMessage() {
        final Outcome outcome = run("run", "--no-such-option", "1");

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--no-such-option");
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void abnormalServerExitFailsTheWholeRunAndLeavesNoPartialResult() {
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run(
                "run",
                "--warmup",
                "300ms",
                "--measure",
                "5s",
                "--output",
                result.toString(),
                "--chaos-kill-server-after",
                "700ms");

        assertThat(outcome.exit).isEqualTo(1);
        assertThat(outcome.err).contains("서버");
        assertThat(result).doesNotExist();
    }

    @SuppressWarnings({"PMD.AvoidDuplicateLiterals", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject openRun(final String... extra)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("open.json");
        final List<String> args = new ArrayList<>(List.of(
                "run",
                "--load-model",
                "open",
                "--rate",
                "50",
                "--warmup",
                "300ms",
                "--measure",
                "2s",
                "--repetitions",
                "1",
                "--output",
                result.toString()));
        args.addAll(Arrays.asList(extra));
        final Outcome outcome = run(args.toArray(new String[0]));
        assertThat(outcome.exit).as(outcome.err).isZero();
        return readResult(result);
    }

    private static double latencyMicros(final JsonObject run, final String percentile) {
        return run.getAsJsonObject("measurement")
                .getAsJsonObject("latencyMicros")
                .get(percentile)
                .getAsDouble();
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void openLoopReportsPercentilesAndKeepsTheScheduledRate()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final JsonObject json = openRun();

        assertThat(json.getAsJsonObject("metadata")
                        .getAsJsonObject("config")
                        .get("loadModel")
                        .getAsString())
                .isEqualTo("open-loop");
        final JsonObject run = firstRun(json);
        assertThat(latencyMicros(run, "p50")).isPositive();
        assertThat(latencyMicros(run, "p99")).isGreaterThanOrEqualTo(latencyMicros(run, "p50"));
        assertThat(latencyMicros(run, "p999")).isGreaterThanOrEqualTo(latencyMicros(run, "p99"));
        final JsonObject measurement = run.getAsJsonObject("measurement");
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());

        assertThat(measurement.get("requests").getAsLong()).isBetween(80L, 120L);
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void openLoopP99ReflectsInjectedServerDelay()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final JsonObject delayed = openRun("--server-delay", "100ms");

        assertThat(latencyMicros(firstRun(delayed), "p99")).isGreaterThanOrEqualTo(95_000);
        assertThat(firstRun(delayed)
                        .getAsJsonObject("measurement")
                        .get("errors")
                        .getAsLong())
                .isZero();
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void repetitionsAreSummarizedAsMedianAndRange()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("reps.json");

        final Outcome outcome = run(
                "run",
                "--load-model",
                "open",
                "--rate",
                "50",
                "--warmup",
                "100ms",
                "--measure",
                "500ms",
                "--repetitions",
                "3",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        assertThat(json.getAsJsonArray("runs")).hasSize(3);
        final JsonObject p99 =
                json.getAsJsonObject("summary").getAsJsonObject("latencyMicros").getAsJsonObject("p99");
        assertThat(p99.get("min").getAsDouble())
                .isLessThanOrEqualTo(p99.get("median").getAsDouble());
        assertThat(p99.get("median").getAsDouble())
                .isLessThanOrEqualTo(p99.get("max").getAsDouble());
        assertThat(json.getAsJsonObject("summary")
                        .getAsJsonObject("throughputPerSecond")
                        .has("median"))
                .isTrue();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void rateAsPercentOfSaturationIsResolvedFromAClosedLoopRun()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final JsonObject json = openRun("--rate", "50%");

        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        final double saturation = config.get("saturationThroughputPerSecond").getAsDouble();
        assertThat(saturation).isPositive();
        assertThat(config.get("rateTargetPerSecond").getAsDouble()).isCloseTo(saturation * 0.5, Offset.offset(1.0));
    }

    @Test
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void generatorThatCannotKeepTheScheduleIsFlagged()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {

        final JsonObject json = openRun("--rate", "50000000");

        assertThat(firstRun(json)
                        .getAsJsonObject("measurement")
                        .get("loadgenBottleneck")
                        .getAsBoolean())
                .isTrue();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void openLoopWithoutRateIsAConfigurationError() {
        final Outcome outcome = run("run", "--load-model", "open");

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--rate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void tlsSmokeRunEndsWithoutErrorsAndRecordsTheNegotiatedParameters(final String transport)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("tls-" + transport + ".json");

        final Outcome outcome = runTls(
                "run",
                "--transport",
                transport,
                "--warmup",
                "300ms",
                "--measure",
                "1s",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        assertThat(config.get("tls").getAsBoolean()).isTrue();
        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());

        final JsonObject negotiated = measurement.getAsJsonObject("negotiatedTls");
        assertThat(negotiated.get("protocol").getAsString()).isEqualTo("TLSv1.3");
        assertThat(negotiated.get("cipherSuite").getAsString()).isEqualTo("TLS_AES_128_GCM_SHA256");
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void plaintextIsMarkedAsAHarnessOnlyControl() throws IOException {
        final Path result = dir.resolve("plain.json");

        final Outcome outcome = run(
                "run", "--warmup", "100ms", "--measure", "500ms", "--repetitions", "1", "--output", result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject config = readResult(result).getAsJsonObject("metadata").getAsJsonObject("config");
        assertThat(config.get("tls").getAsBoolean()).isFalse();
        assertThat(config.get("plaintextControl").getAsBoolean()).isTrue();
        assertThat(firstRun(readResult(result)).getAsJsonObject("measurement").has("negotiatedTls"))
                .isFalse();
    }

    @SuppressWarnings({"PMD.AvoidDuplicateLiterals", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject plan(final String... extra)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("plan.json");
        final List<String> args = new ArrayList<>(List.of("matrix", "--plan", "--output", result.toString()));
        args.addAll(Arrays.asList(extra));
        final Outcome outcome = execute(args.toArray(new String[0]));
        assertThat(outcome.exit).as(outcome.err).isZero();
        return readResult(result);
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void coreMatrixPlanIsTheEightTlsCells()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final JsonObject json = plan();

        final JsonArray cells = json.getAsJsonArray("cells");
        assertThat(cells).hasSize(8);
        final Set<String> seen = new HashSet<>();
        for (final JsonElement element : cells) {
            final JsonObject cell = element.getAsJsonObject();
            assertThat(cell.get("tls").getAsBoolean()).isTrue();
            seen.add(cell.get("transport").getAsString() + "/"
                    + cell.get("connections").getAsInt() + "/"
                    + cell.get("bodyBytes").getAsInt());
        }
        assertThat(seen)
                .containsExactlyInAnyOrder(
                        "nio/1/64",
                        "nio/1/1024",
                        "nio/100/64",
                        "nio/100/1024",
                        "netty/1/64",
                        "netty/1/1024",
                        "netty/100/64",
                        "netty/100/1024");
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void extendedMatrixAddsThousandConnectionsLargeBodiesAndPlaintext()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final JsonObject json = plan("--extended");

        boolean thousand = false;
        boolean large = false;
        boolean plaintext = false;
        for (final JsonElement element : json.getAsJsonArray("cells")) {
            final JsonObject cell = element.getAsJsonObject();
            thousand |= cell.get("connections").getAsInt() == 1000;
            large |= cell.get("bodyBytes").getAsInt() == 65_536;
            plaintext |= !cell.get("tls").getAsBoolean();
        }
        assertThat(json.getAsJsonArray("cells").size()).isGreaterThan(8);
        assertThat(thousand && large && plaintext).isTrue();
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void matrixRunProducesCellsWithMedianRangeErrorsAndATableFromTheJson()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("matrix.json");

        final Outcome outcome = execute(
                "matrix",
                "--connections-list",
                "1",
                "--bodies-list",
                "64",
                "--warmup",
                "200ms",
                "--measure",
                "600ms",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        assertThat(json.get("status").getAsString()).isEqualTo("OK");
        assertThat(json.getAsJsonObject("metadata").get("jdk").getAsString()).isNotBlank();
        final JsonArray cells = json.getAsJsonArray("cells");
        assertThat(cells).hasSize(2);
        for (final JsonElement element : cells) {
            final JsonObject cell = element.getAsJsonObject();
            final JsonObject closed = cell.getAsJsonObject("closedLoop");
            assertThat(closed.getAsJsonObject("summary")
                            .getAsJsonObject("throughputPerSecond")
                            .has("median"))
                    .isTrue();
            assertThat(closed.getAsJsonObject("summary")
                            .getAsJsonObject("throughputPerSecond")
                            .has("min"))
                    .isTrue();
            final JsonObject open = cell.getAsJsonObject("openLoop");
            assertThat(open.has("50") && open.has("80")).isTrue();
            assertThat(open.getAsJsonObject("50")
                            .getAsJsonObject("config")
                            .get("rateFractionOfSaturation")
                            .getAsDouble())
                    .isEqualTo(0.5);
            assertThat(cell.get("errors").getAsLong()).isZero();
            assertThat(cell.has("unknown")).isTrue();
        }

        final Outcome table = execute("table", "--input", result.toString());
        assertThat(table.exit).as(table.err).isZero();
        assertThat(table.out).contains("| transport").contains("nio").contains("netty");
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void tableOfAMissingFileFailsWithAClearMessage() {
        final Outcome outcome =
                execute("table", "--input", dir.resolve("absent.json").toString());

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("absent.json");
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void resultCarriesResourceUsageNextToThroughput(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("resources.json");

        final Outcome outcome = run(
                "run",
                "--transport",
                transport,
                "--warmup",
                "300ms",
                "--measure",
                "1500ms",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject measurement = firstRun(readResult(result)).getAsJsonObject("measurement");
        assertThat(measurement.get("throughputPerSecond").getAsDouble()).isPositive();
        final JsonObject resources = measurement.getAsJsonObject("resources");
        for (final String role : new String[] {SERVER_ROLE, "loadgen"}) {
            final JsonObject resource = resources.getAsJsonObject(role);
            assertThat(resource.get("cpuSeconds").getAsDouble())
                    .as(role + " cpu")
                    .isPositive();
            assertThat(resource.get("cpuCores").getAsDouble()).isPositive();
            assertThat(resource.get("rssBytes").getAsLong()).as(role + " rss").isPositive();
            assertThat(resource.get("threads").getAsInt()).isPositive();
            assertThat(resource.get("heapUsedBytes").getAsLong()).isPositive();
            assertThat(resource.get("gcCount").getAsLong()).isGreaterThanOrEqualTo(0);
            assertThat(resource.get("gcTimeMillis").getAsLong()).isGreaterThanOrEqualTo(0);
            assertThat(resource.get("allocatedBytes").getAsLong())
                    .as(role + " alloc")
                    .isPositive();
        }
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void jfrOptionRecordsBothProcesses() throws IOException, InterruptedException {
        final Path result = dir.resolve("jfr.json");
        final Path profiles = dir.resolve("profiles");

        final Outcome outcome = run(
                "run",
                "--warmup",
                "200ms",
                "--measure",
                "800ms",
                "--repetitions",
                "1",
                "--jfr",
                "--profile-dir",
                profiles.toString(),
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        try (Stream<Path> files = Files.list(profiles)) {
            final List<String> names = files.map(
                            p -> Objects.requireNonNull(p.getFileName()).toString())
                    .toList();
            assertThat(names).anyMatch(n -> n.startsWith("server-") && n.endsWith(".jfr"));
            assertThat(names).anyMatch(n -> n.startsWith("loadgen-") && n.endsWith(".jfr"));
        }
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void missingAsyncProfilerLibraryFailsWithAClearMessage() {
        final Outcome outcome = run(
                "run", "--async-profiler", dir.resolve("libasyncProfiler.so").toString());

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--async-profiler").contains("libasyncProfiler.so");
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void stallScenarioDetectsAPeerThatStoppedReadingWithTheExistingTimers(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("stall-" + transport + ".json");

        final Outcome outcome = run(
                "stall",
                "--transport",
                transport,
                "--idle-ping",
                "500ms",
                "--ack-timeout",
                "1s",
                "--max-wait",
                "40s",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        assertThat(json.get("kind").getAsString()).isEqualTo("write-stall");
        final JsonObject stall = json.getAsJsonObject("stall");
        assertThat(stall.get("detected").getAsBoolean()).isTrue();

        assertThat(stall.get("detectionMillis").getAsLong()).isBetween(1L, 30_000L);
        final JsonObject close = stall.getAsJsonObject("close");
        assertThat(close.get("kind").getAsString()).isNotBlank();
        assertThat(close.has("cause")).isTrue();
        final JsonObject memory = stall.getAsJsonObject("memory");
        assertThat(memory.get("baselineRssBytes").getAsLong()).isPositive();
        assertThat(memory.get("peakRssBytes").getAsLong())
                .isGreaterThanOrEqualTo(memory.get("baselineRssBytes").getAsLong());
        assertThat(memory.has("peakGrowthBytes")).isTrue();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void stallScenarioFailsWhenTheStalledPeerIsNeverDetected() {

        final Outcome outcome = run("stall", "--idle-ping", "0s", "--ack-timeout", "1s", "--max-wait", "4s");

        assertThat(outcome.exit).isEqualTo(1);
        assertThat(outcome.err).contains("감지");
    }

    @Test
    @SuppressWarnings({
        "PMD.AvoidDuplicateLiterals",
        "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
        "PMD.UnitTestContainsTooManyAsserts"
    })
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidDuplicateLiterals",
            reason =
                    "This scenario repeats public CLI flags and JSON keys verbatim so the test documents the command and output contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void soakDefaultsToOneHourAndLongSelectsEightHours()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path normal = dir.resolve("soak-plan.json");
        final Path longer = dir.resolve("soak-plan-long.json");

        assertThat(execute("soak", "--plan", "--output", normal.toString()).exit)
                .isZero();
        assertThat(execute("soak", "--plan", "--long", "--output", longer.toString()).exit)
                .isZero();

        assertThat(readResult(normal)
                        .getAsJsonObject("config")
                        .get("durationMillis")
                        .getAsLong())
                .isEqualTo(3_600_000L);
        assertThat(readResult(longer)
                        .getAsJsonObject("config")
                        .get("durationMillis")
                        .getAsLong())
                .isEqualTo(28_800_000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void soakRecordsResourceTrendsAndLeakCount(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("soak-" + transport + ".json");

        final Outcome outcome = run(
                "soak",
                "--transport",
                transport,
                "--duration",
                "6s",
                "--warmup",
                "500ms",
                "--sample-interval",
                "1s",
                "--rate",
                "50",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        assertThat(json.get("kind").getAsString()).isEqualTo("soak");
        for (final String role : new String[] {SERVER_ROLE, "loadgen"}) {
            final JsonArray series = json.getAsJsonObject("series").getAsJsonArray(role);
            assertThat(series.size()).as(role + " samples").isGreaterThanOrEqualTo(4);
            final JsonObject last = series.get(series.size() - 1).getAsJsonObject();
            assertThat(last.get("rssBytes").getAsLong()).isPositive();
            assertThat(last.get("threads").getAsInt()).isPositive();
            assertThat(last.get("tSeconds").getAsDouble()).isGreaterThan(3.0);
            assertThat(last.has("gcCount")).isTrue();
        }
        assertThat(json.getAsJsonObject("leaks").get("count").getAsLong()).isZero();
        assertThat(json.getAsJsonObject("trend").getAsJsonObject(SERVER_ROLE).has("rssGrowthBytesPerHour"))
                .isTrue();
        assertThat(json.getAsJsonObject("load").get("errors").getAsLong()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tcp", "websocket"})
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void nettyBindingsRunWithANettyClientAndRecordTheBinding(final String binding)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("binding-" + binding + ".json");

        final Outcome outcome = run(
                "run",
                "--transport",
                "netty",
                "--binding",
                binding,
                "--loadgen-transport",
                "netty",
                "--warmup",
                "300ms",
                "--measure",
                "1s",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        assertThat(config.get("binding").getAsString()).isEqualTo(binding);
        assertThat(config.get("loadgenTransport").getAsString()).isEqualTo("netty");
        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());
        assertThat(measurement.get("requests").getAsLong()).isPositive();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void websocketBindingNeedsNettyOnBothSides() {
        final Outcome outcome = run("run", "--transport", "nio", "--binding", "websocket");

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("--binding");
    }

    @Test
    void invalidRateRetainsItsParsingCause() {
        assertThatThrownBy(() -> RunConfig.parse(List.of("--load-model", "open", "--rate", "invalid")))
                .isInstanceOf(RunConfig.Invalid.class)
                .hasCauseInstanceOf(NumberFormatException.class);
    }

    @Test
    void matrixRejectsTrailingEmptyTransport() {
        assertThat(execute(
                        "matrix",
                        "--transports",
                        "netty-tcp,",
                        "--connections-list",
                        "1",
                        "--bodies-list",
                        "64",
                        "--plan"))
                .as("matrix rejects empty transport items")
                .extracting(outcome -> outcome.exit == 2, outcome -> outcome.err.contains("--transports"))
                .containsExactly(true, true);
    }

    @Test
    void matrixRejectsTrailingEmptyConnection() {
        assertThat(execute("matrix", "--connections-list", "1,", "--bodies-list", "64", "--plan"))
                .as("matrix rejects empty connection items")
                .extracting(outcome -> outcome.exit == 2, outcome -> outcome.err.contains("--connections-list"))
                .containsExactly(true, true);
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void tcpAndWebSocketBindingsComeOutInTheSameSchema()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Path result = dir.resolve("bindings.json");

        final Outcome outcome = execute(
                "matrix",
                "--transports",
                "netty-tcp,netty-ws",
                "--connections-list",
                "1",
                "--bodies-list",
                "64",
                "--warmup",
                "200ms",
                "--measure",
                "600ms",
                "--repetitions",
                "1",
                "--output",
                result.toString());

        assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonArray cells = readResult(result).getAsJsonArray("cells");
        assertThat(cells).hasSize(2);
        final JsonObject tcp = cells.get(0).getAsJsonObject();
        final JsonObject websocket = cells.get(1).getAsJsonObject();
        assertThat(tcp.get("transport").getAsString()).isEqualTo("netty-tcp");
        assertThat(websocket.get("transport").getAsString()).isEqualTo("netty-ws");
        assertThat(websocket.keySet()).isEqualTo(tcp.keySet());
        assertThat(websocket
                        .getAsJsonObject("closedLoop")
                        .getAsJsonObject("summary")
                        .keySet())
                .isEqualTo(tcp.getAsJsonObject("closedLoop")
                        .getAsJsonObject("summary")
                        .keySet());
        assertThat(websocket.get("errors").getAsLong()).isZero();
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void tableOfAPlanFileIsAConfigurationError() throws IOException, InterruptedException {
        final Path plan = dir.resolve("plan-for-table.json");
        assertThat(execute("matrix", "--plan", "--output", plan.toString()).exit)
                .isZero();

        final Outcome outcome = execute("table", "--input", plan.toString());

        assertThat(outcome.exit).isEqualTo(2);
        assertThat(outcome.err).contains("status");
    }
}
