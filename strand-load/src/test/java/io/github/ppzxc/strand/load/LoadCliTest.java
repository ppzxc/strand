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
import org.assertj.core.api.SoftAssertions;
import org.assertj.core.data.Offset;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason =
                "Independent CLI and JSON contract cases repeat exact inputs; shared constants would couple expected values to fixtures.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class LoadCliTest {
    @TempDir
    Path dir;

    private record Outcome(int exit, String out, String err) {}

    private static Outcome run(final String... args) {
        final List<String> all = new ArrayList<>(Arrays.asList(args));
        if (all.contains("--tls-on")) {
            all.remove("--tls-on");
        } else {
            all.add("--plaintext");
        }
        return execute(all.toArray(new String[0]));
    }

    private static Outcome runTls(final String... args) {
        final List<String> all = new ArrayList<>(Arrays.asList(args));
        all.add("--tls-on");
        return run(all.toArray(new String[0]));
    }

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
    void invalidLoadgenPortIsReportedAsConfigurationError(final String invalidPort) {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("설정 오류", "--port");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void smokeRunEndsWithoutErrorsAndRecordsTheServerTransport(final String transport)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        softly.assertThat(json.get("schemaVersion").getAsInt()).isEqualTo(1);
        softly.assertThat(json.get("status").getAsString()).isEqualTo("OK");
        final JsonObject metadata = json.getAsJsonObject("metadata");
        softly.assertThat(metadata.get("jdk").getAsString()).isNotBlank();
        softly.assertThat(metadata.get("os").getAsString()).isNotBlank();
        softly.assertThat(metadata.get("cores").getAsInt()).isPositive();
        softly.assertThat(metadata.has("gitSha")).isTrue();
        final JsonObject config = metadata.getAsJsonObject("config");
        softly.assertThat(config.get("transport").getAsString()).isEqualTo(transport);

        softly.assertThat(config.get("loadgenTransport").getAsString()).isEqualTo("nio");
        softly.assertThat(config.get("connections").getAsInt()).isEqualTo(1);
        softly.assertThat(config.get("bodyBytes").getAsInt()).isEqualTo(64);
        softly.assertThat(config.get("loadModel").getAsString()).isEqualTo("closed-loop");
        softly.assertThat(config.get("tls").getAsBoolean()).isFalse();

        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        final long requests = measurement.get("requests").getAsLong();
        softly.assertThat(requests).isPositive();
        softly.assertThat(measurement.get("responses").getAsLong()).isEqualTo(requests);
        softly.assertThat(measurement.get("errors").getAsLong()).isZero();
        softly.assertThat(measurement.get("unknown").getAsLong()).isZero();
        softly.assertThat(measurement.get("throughputPerSecond").getAsDouble()).isPositive();
        softly.assertAll();
    }

    @Test
    void processesAreGoneAfterTheRun()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run(
                "run", "--warmup", "200ms", "--measure", "500ms", "--repetitions", "1", "--output", result.toString());

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject processes = firstRun(readResult(result)).getAsJsonObject("processes");
        for (final String role : new String[] {"server", "loadgen"}) {
            final long pid = processes.get(role).getAsLong();
            softly.assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive))
                    .as(role + " pid " + pid)
                    .isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void invalidConfigurationFailsBeforeAnyProcessStarts() {
        final SoftAssertions softly = new SoftAssertions();
        final Path result = dir.resolve("result.json");

        final Outcome outcome = run("run", "--connections", "0", "--output", result.toString());

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--connections");
        softly.assertThat(result).doesNotExist();
        softly.assertAll();
    }

    @Test
    void unknownTransportFailsWithAClearMessage() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome = run("run", "--transport", "carrier-pigeon");

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--transport").contains("carrier-pigeon");
        softly.assertAll();
    }

    @Test
    void unknownOptionFailsWithAClearMessage() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome = run("run", "--no-such-option", "1");

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--no-such-option");
        softly.assertAll();
    }

    @Test
    void abnormalServerExitFailsTheWholeRunAndLeavesNoPartialResult() {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).isEqualTo(1);
        softly.assertThat(outcome.err).contains("서버");
        softly.assertThat(result).doesNotExist();
        softly.assertAll();
    }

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
    void openLoopReportsPercentilesAndKeepsTheScheduledRate()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final JsonObject json = openRun();

        softly.assertThat(json.getAsJsonObject("metadata")
                        .getAsJsonObject("config")
                        .get("loadModel")
                        .getAsString())
                .isEqualTo("open-loop");
        final JsonObject run = firstRun(json);
        softly.assertThat(latencyMicros(run, "p50")).isPositive();
        softly.assertThat(latencyMicros(run, "p99")).isGreaterThanOrEqualTo(latencyMicros(run, "p50"));
        softly.assertThat(latencyMicros(run, "p999")).isGreaterThanOrEqualTo(latencyMicros(run, "p99"));
        final JsonObject measurement = run.getAsJsonObject("measurement");
        softly.assertThat(measurement.get("errors").getAsLong()).isZero();
        softly.assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());

        softly.assertThat(measurement.get("requests").getAsLong()).isBetween(80L, 120L);
        softly.assertAll();
    }

    @Test
    void openLoopP99ReflectsInjectedServerDelay()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final JsonObject delayed = openRun("--server-delay", "100ms");

        softly.assertThat(latencyMicros(firstRun(delayed), "p99")).isGreaterThanOrEqualTo(95_000);
        softly.assertThat(firstRun(delayed)
                        .getAsJsonObject("measurement")
                        .get("errors")
                        .getAsLong())
                .isZero();
        softly.assertAll();
    }

    @Test
    void repetitionsAreSummarizedAsMedianAndRange()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        softly.assertThat(json.getAsJsonArray("runs")).hasSize(3);
        final JsonObject p99 =
                json.getAsJsonObject("summary").getAsJsonObject("latencyMicros").getAsJsonObject("p99");
        softly.assertThat(p99.get("min").getAsDouble())
                .isLessThanOrEqualTo(p99.get("median").getAsDouble());
        softly.assertThat(p99.get("median").getAsDouble())
                .isLessThanOrEqualTo(p99.get("max").getAsDouble());
        softly.assertThat(json.getAsJsonObject("summary")
                        .getAsJsonObject("throughputPerSecond")
                        .has("median"))
                .isTrue();
        softly.assertAll();
    }

    @Test
    void rateAsPercentOfSaturationIsResolvedFromAClosedLoopRun()
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final JsonObject json = openRun("--rate", "50%");

        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        final double saturation = config.get("saturationThroughputPerSecond").getAsDouble();
        softly.assertThat(saturation).isPositive();
        softly.assertThat(config.get("rateTargetPerSecond").getAsDouble())
                .isCloseTo(saturation * 0.5, Offset.offset(1.0));
        softly.assertAll();
    }

    @Test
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
    void openLoopWithoutRateIsAConfigurationError() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome = run("run", "--load-model", "open");

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--rate");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void tlsSmokeRunEndsWithoutErrorsAndRecordsTheNegotiatedParameters(final String transport)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        softly.assertThat(config.get("tls").getAsBoolean()).isTrue();
        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        softly.assertThat(measurement.get("errors").getAsLong()).isZero();
        softly.assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());

        final JsonObject negotiated = measurement.getAsJsonObject("negotiatedTls");
        softly.assertThat(negotiated.get("protocol").getAsString()).isEqualTo("TLSv1.3");
        softly.assertThat(negotiated.get("cipherSuite").getAsString()).isEqualTo("TLS_AES_128_GCM_SHA256");
        softly.assertAll();
    }

    @Test
    void plaintextIsMarkedAsAHarnessOnlyControl() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final Path result = dir.resolve("plain.json");

        final Outcome outcome = run(
                "run", "--warmup", "100ms", "--measure", "500ms", "--repetitions", "1", "--output", result.toString());

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject config = readResult(result).getAsJsonObject("metadata").getAsJsonObject("config");
        softly.assertThat(config.get("tls").getAsBoolean()).isFalse();
        softly.assertThat(config.get("plaintextControl").getAsBoolean()).isTrue();
        softly.assertThat(firstRun(readResult(result))
                        .getAsJsonObject("measurement")
                        .has("negotiatedTls"))
                .isFalse();
        softly.assertAll();
    }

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
    void coreMatrixPlanIsTheEightTlsCells()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final JsonObject json = plan();

        final JsonArray cells = json.getAsJsonArray("cells");
        softly.assertThat(cells).hasSize(8);
        final Set<String> seen = new HashSet<>();
        for (final JsonElement element : cells) {
            final JsonObject cell = element.getAsJsonObject();
            softly.assertThat(cell.get("tls").getAsBoolean()).isTrue();
            seen.add(cell.get("transport").getAsString() + "/"
                    + cell.get("connections").getAsInt() + "/"
                    + cell.get("bodyBytes").getAsInt());
        }
        softly.assertThat(seen)
                .containsExactlyInAnyOrder(
                        "nio/1/64",
                        "nio/1/1024",
                        "nio/100/64",
                        "nio/100/1024",
                        "netty/1/64",
                        "netty/1/1024",
                        "netty/100/64",
                        "netty/100/1024");
        softly.assertAll();
    }

    @Test
    void extendedMatrixAddsThousandConnectionsLargeBodiesAndPlaintext()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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
        softly.assertThat(json.getAsJsonArray("cells").size()).isGreaterThan(8);
        softly.assertThat(thousand && large && plaintext).isTrue();
        softly.assertAll();
    }

    @Test
    void matrixRunProducesCellsWithMedianRangeErrorsAndATableFromTheJson()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        softly.assertThat(json.get("status").getAsString()).isEqualTo("OK");
        softly.assertThat(json.getAsJsonObject("metadata").get("jdk").getAsString())
                .isNotBlank();
        final JsonArray cells = json.getAsJsonArray("cells");
        softly.assertThat(cells).hasSize(2);
        for (final JsonElement element : cells) {
            final JsonObject cell = element.getAsJsonObject();
            final JsonObject closed = cell.getAsJsonObject("closedLoop");
            softly.assertThat(closed.getAsJsonObject("summary")
                            .getAsJsonObject("throughputPerSecond")
                            .has("median"))
                    .isTrue();
            softly.assertThat(closed.getAsJsonObject("summary")
                            .getAsJsonObject("throughputPerSecond")
                            .has("min"))
                    .isTrue();
            final JsonObject open = cell.getAsJsonObject("openLoop");
            softly.assertThat(open.has("50") && open.has("80")).isTrue();
            softly.assertThat(open.getAsJsonObject("50")
                            .getAsJsonObject("config")
                            .get("rateFractionOfSaturation")
                            .getAsDouble())
                    .isEqualTo(0.5);
            softly.assertThat(cell.get("errors").getAsLong()).isZero();
            softly.assertThat(cell.has("unknown")).isTrue();
        }

        final Outcome table = execute("table", "--input", result.toString());
        softly.assertThat(table.exit).as(table.err).isZero();
        softly.assertThat(table.out).contains("| transport").contains("nio").contains("netty");
        softly.assertAll();
    }

    @Test
    void tableOfAMissingFileFailsWithAClearMessage() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome =
                execute("table", "--input", dir.resolve("absent.json").toString());

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("absent.json");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void resultCarriesResourceUsageNextToThroughput(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject measurement = firstRun(readResult(result)).getAsJsonObject("measurement");
        softly.assertThat(measurement.get("throughputPerSecond").getAsDouble()).isPositive();
        final JsonObject resources = measurement.getAsJsonObject("resources");
        for (final String role : new String[] {"server", "loadgen"}) {
            final JsonObject roleResources = resources.getAsJsonObject(role);
            softly.assertThat(roleResources.get("cpuSeconds").getAsDouble())
                    .as(role + " cpu")
                    .isPositive();
            softly.assertThat(roleResources.get("cpuCores").getAsDouble()).isPositive();
            softly.assertThat(roleResources.get("rssBytes").getAsLong())
                    .as(role + " rss")
                    .isPositive();
            softly.assertThat(roleResources.get("threads").getAsInt()).isPositive();
            softly.assertThat(roleResources.get("heapUsedBytes").getAsLong()).isPositive();
            softly.assertThat(roleResources.get("gcCount").getAsLong()).isGreaterThanOrEqualTo(0);
            softly.assertThat(roleResources.get("gcTimeMillis").getAsLong()).isGreaterThanOrEqualTo(0);
            softly.assertThat(roleResources.get("allocatedBytes").getAsLong())
                    .as(role + " alloc")
                    .isPositive();
        }
        softly.assertAll();
    }

    @Test
    void jfrOptionRecordsBothProcesses() throws IOException, InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        try (Stream<Path> files = Files.list(profiles)) {
            final List<String> names = files.map(
                            p -> Objects.requireNonNull(p.getFileName()).toString())
                    .toList();
            softly.assertThat(names).anyMatch(n -> n.startsWith("server-") && n.endsWith(".jfr"));
            softly.assertThat(names).anyMatch(n -> n.startsWith("loadgen-") && n.endsWith(".jfr"));
        }
        softly.assertAll();
    }

    @Test
    void missingAsyncProfilerLibraryFailsWithAClearMessage() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome = run(
                "run", "--async-profiler", dir.resolve("libasyncProfiler.so").toString());

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--async-profiler").contains("libasyncProfiler.so");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void stallScenarioDetectsAPeerThatStoppedReadingWithTheExistingTimers(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        softly.assertThat(json.get("kind").getAsString()).isEqualTo("write-stall");
        final JsonObject stall = json.getAsJsonObject("stall");
        softly.assertThat(stall.get("detected").getAsBoolean()).isTrue();

        softly.assertThat(stall.get("detectionMillis").getAsLong()).isBetween(1L, 30_000L);
        final JsonObject close = stall.getAsJsonObject("close");
        softly.assertThat(close.get("kind").getAsString()).isNotBlank();
        softly.assertThat(close.has("cause")).isTrue();
        final JsonObject memory = stall.getAsJsonObject("memory");
        softly.assertThat(memory.get("baselineRssBytes").getAsLong()).isPositive();
        softly.assertThat(memory.get("peakRssBytes").getAsLong())
                .isGreaterThanOrEqualTo(memory.get("baselineRssBytes").getAsLong());
        softly.assertThat(memory.has("peakGrowthBytes")).isTrue();
        softly.assertAll();
    }

    @Test
    void stallScenarioFailsWhenTheStalledPeerIsNeverDetected() {
        final SoftAssertions softly = new SoftAssertions();

        final Outcome outcome = run("stall", "--idle-ping", "0s", "--ack-timeout", "1s", "--max-wait", "4s");

        softly.assertThat(outcome.exit).isEqualTo(1);
        softly.assertThat(outcome.err).contains("감지");
        softly.assertAll();
    }

    @Test
    void soakDefaultsToOneHourAndLongSelectsEightHours()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Path normal = dir.resolve("soak-plan.json");
        final Path longer = dir.resolve("soak-plan-long.json");

        softly.assertThat(execute("soak", "--plan", "--output", normal.toString()).exit)
                .isZero();
        softly.assertThat(execute("soak", "--plan", "--long", "--output", longer.toString()).exit)
                .isZero();

        softly.assertThat(readResult(normal)
                        .getAsJsonObject("config")
                        .get("durationMillis")
                        .getAsLong())
                .isEqualTo(3_600_000L);
        softly.assertThat(readResult(longer)
                        .getAsJsonObject("config")
                        .get("durationMillis")
                        .getAsLong())
                .isEqualTo(28_800_000L);
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void soakRecordsResourceTrendsAndLeakCount(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        softly.assertThat(json.get("kind").getAsString()).isEqualTo("soak");
        for (final String role : new String[] {"server", "loadgen"}) {
            final JsonArray series = json.getAsJsonObject("series").getAsJsonArray(role);
            softly.assertThat(series.size()).as(role + " samples").isGreaterThanOrEqualTo(4);
            final JsonObject last = series.get(series.size() - 1).getAsJsonObject();
            softly.assertThat(last.get("rssBytes").getAsLong()).isPositive();
            softly.assertThat(last.get("threads").getAsInt()).isPositive();
            softly.assertThat(last.get("tSeconds").getAsDouble()).isGreaterThan(3.0);
            softly.assertThat(last.has("gcCount")).isTrue();
        }
        softly.assertThat(json.getAsJsonObject("leaks").get("count").getAsLong())
                .isZero();
        softly.assertThat(
                        json.getAsJsonObject("trend").getAsJsonObject("server").has("rssGrowthBytesPerHour"))
                .isTrue();
        softly.assertThat(json.getAsJsonObject("load").get("errors").getAsLong())
                .isZero();
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tcp", "websocket"})
    void nettyBindingsRunWithANettyClientAndRecordTheBinding(final String binding)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonObject json = readResult(result);
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        softly.assertThat(config.get("binding").getAsString()).isEqualTo(binding);
        softly.assertThat(config.get("loadgenTransport").getAsString()).isEqualTo("netty");
        final JsonObject measurement = firstRun(json).getAsJsonObject("measurement");
        softly.assertThat(measurement.get("errors").getAsLong()).isZero();
        softly.assertThat(measurement.get("responses").getAsLong())
                .isEqualTo(measurement.get("requests").getAsLong());
        softly.assertThat(measurement.get("requests").getAsLong()).isPositive();
        softly.assertAll();
    }

    @Test
    void websocketBindingNeedsNettyOnBothSides() {
        final SoftAssertions softly = new SoftAssertions();
        final Outcome outcome = run("run", "--transport", "nio", "--binding", "websocket");

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("--binding");
        softly.assertAll();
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
    void tcpAndWebSocketBindingsComeOutInTheSameSchema()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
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

        softly.assertThat(outcome.exit).as(outcome.err).isZero();
        final JsonArray cells = readResult(result).getAsJsonArray("cells");
        softly.assertThat(cells).hasSize(2);
        final JsonObject tcp = cells.get(0).getAsJsonObject();
        final JsonObject webSocketCell = cells.get(1).getAsJsonObject();
        softly.assertThat(tcp.get("transport").getAsString()).isEqualTo("netty-tcp");
        softly.assertThat(webSocketCell.get("transport").getAsString()).isEqualTo("netty-ws");
        softly.assertThat(webSocketCell.keySet()).isEqualTo(tcp.keySet());
        softly.assertThat(webSocketCell
                        .getAsJsonObject("closedLoop")
                        .getAsJsonObject("summary")
                        .keySet())
                .isEqualTo(tcp.getAsJsonObject("closedLoop")
                        .getAsJsonObject("summary")
                        .keySet());
        softly.assertThat(webSocketCell.get("errors").getAsLong()).isZero();
        softly.assertAll();
    }

    @Test
    void tableOfAPlanFileIsAConfigurationError() throws IOException, InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
        final Path plan = dir.resolve("plan-for-table.json");
        softly.assertThat(execute("matrix", "--plan", "--output", plan.toString()).exit)
                .isZero();

        final Outcome outcome = execute("table", "--input", plan.toString());

        softly.assertThat(outcome.exit).isEqualTo(2);
        softly.assertThat(outcome.err).contains("status");
        softly.assertAll();
    }
}
