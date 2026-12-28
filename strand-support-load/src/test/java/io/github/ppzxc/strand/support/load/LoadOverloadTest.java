package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LoadOverloadTest {
    private static final String RECOVERY = "recovery";

    @TempDir
    Path dir;

    private CliOutcome overload(final String... args) {
        return CliOutcome.executeTo(
                dir.resolve("result.json"),
                CliOutcome.concat(new String[] {"overload", "--plaintext", "--warmup", "1s"}, args));
    }

    private JsonObject result() throws IOException {
        return CliOutcome.read(dir.resolve("result.json"));
    }

    private static long failures(final JsonObject phase, final String kind) {
        return phase.getAsJsonObject("failures").get(kind).getAsLong();
    }

    @Test
    void overloadIsRejectedPerRequestOnTheSameConnectionsAndThenRecovers() throws IOException {
        final CliOutcome outcome = overload(
                "--saturation",
                "100",
                "--request-limit",
                "20",
                "--connections",
                "2",
                "--server-delay",
                "300ms",
                "--overload-rate",
                "1000%",
                "--measure",
                "7s");

        final JsonObject json = result();
        VerdictAssert.agrees(json, outcome.exit());
        assertThat(json.get("kind").getAsString()).isEqualTo("overload");
        assertThat(CliOutcome.objects(json, "violations")).isEmpty();
        final List<JsonObject> phases = CliOutcome.objects(json, "phases");
        assertThat(phases)
                .extracting(phase -> phase.get("name").getAsString() + " "
                        + phase.get("rateTargetPerSecond").getAsDouble() + " "
                        + phase.get("seconds").getAsLong())
                .containsExactly("baseline 50.0 7", "overload 1000.0 7", "recovery 50.0 7");
        final JsonObject overloaded = phases.get(1);
        assertThat(failures(phases.get(0), "localLimit")).isZero();
        assertThat(failures(overloaded, "localLimit") + failures(overloaded, "notProcessed"))
                .isGreaterThan(1000);
        assertThat(failures(overloaded, "unknown")).isZero();
        assertThat(overloaded.get("throughputRatioToLimit").getAsDouble()).isPositive();
        final JsonObject server = overloaded.getAsJsonObject("server");
        assertThat(server.get("samples").getAsInt()).isGreaterThan(3);
        assertThat(server.get("peakRssBytes").getAsLong())
                .isGreaterThanOrEqualTo(server.get("rssBytes").getAsLong())
                .isPositive();
        assertThat(CliOutcome.firstMeasurement(json).get("connectionsEnded").getAsLong())
                .isZero();
        final JsonObject recovery = json.getAsJsonObject(RECOVERY);
        assertThat(recovery.get("recovered").getAsBoolean()).isTrue();
        assertThat(recovery.get("seconds").getAsLong()).isBetween(0L, 2L);
        final List<JsonObject> windows = CliOutcome.objects(json, "windows");
        assertThat(windows).hasSize(21);
        assertThat(windows.get(7).get("phase").getAsString()).isEqualTo("overload");
        assertThat(windows.get(7).keySet()).contains("requests", "responses", "failures", "p99Micros");
        assertThat(json.getAsJsonObject("limit")
                        .get("requestLimitPerConnection")
                        .getAsInt())
                .isEqualTo(20);
        final CliOutcome table = CliOutcome.execute(
                "table", "--input", dir.resolve("result.json").toString());
        assertThat(table.exit()).as(table.err()).isZero();
        assertThat(table.out())
                .contains("| baseline | 50 |", "| overload | 1000 |", "| recovery | 50 |", "회복 시간: ", "판정: ")
                .isEqualTo(outcome.out());
    }

    @Test
    void aServerThatStaysSlowAfterTheOverloadViolatesTheRecoveryAndKeepsTheWholeResult() throws IOException {
        final CliOutcome outcome = overload(
                "--saturation",
                "40",
                "--request-limit",
                "400",
                "--server-delay",
                "2s",
                "--server-delay-after",
                "8500ms",
                "--measure",
                "5s");

        assertThat(outcome.exit()).isEqualTo(1);
        final JsonObject json = result();
        VerdictAssert.agrees(json, outcome.exit());
        assertThat(CliOutcome.objects(json, "violations"))
                .extracting(violation -> violation.get("invariant").getAsString())
                .contains(RECOVERY);
        assertThat(json.getAsJsonObject(RECOVERY).get("recovered").getAsBoolean())
                .isFalse();
        assertThat(json.getAsJsonObject(RECOVERY).has("seconds")).isFalse();
        assertThat(CliOutcome.objects(json, "phases")).hasSize(3);
        assertThat(CliOutcome.objects(json, "windows")).hasSize(15);
    }

    @Test
    void aSearchThatOnlyMeetsACapIsInconclusiveWithTheReasonAndEveryStep() throws IOException {
        final CliOutcome outcome = overload(
                "--request-bytes",
                "64",
                "--response-bytes",
                "524288",
                "--server-delay",
                "400ms",
                "--search-warmup",
                "500ms",
                "--search-measure",
                "2s",
                "--measure",
                "5s",
                "--loadgen-launcher",
                new LauncherScripts(dir).reporting("idle.sh", 0.1, 4, "0-3"),
                "--jfr",
                "--profile-dir",
                dir.resolve("profiles").toString());

        assertThat(outcome.exit()).as(outcome.err()).isEqualTo(1);
        assertThat(dir.resolve("profiles")).isNotEmptyDirectory();
        assertThat(outcome.out()).contains("같은 머신에 있었다");
        final JsonObject json = result();
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        assertThat(config.get("connections").getAsInt()).isEqualTo(1);
        assertThat(config.get("responseBytes").getAsInt()).isEqualTo(524_288);
        assertThat(json.get("verdict").getAsString()).isEqualTo("INCONCLUSIVE");
        assertThat(json.getAsJsonArray("inconclusiveReasons").toString()).contains("32MiB");
        final JsonObject search = json.getAsJsonObject("limit").getAsJsonObject("search");
        assertThat(search.get("found").getAsBoolean()).isFalse();
        assertThat(search.get("sharedHost").getAsBoolean()).isTrue();
        assertThat(search.getAsJsonObject("machines").keySet()).contains("server", "loadgens");
        assertThat(CliOutcome.objects(search, "steps"))
                .extracting(step -> step.get("inflight").getAsInt())
                .containsExactly(8, 16, 32);
        assertThat(CliOutcome.objects(search, "steps"))
                .extracting(step -> step.get("throughputPerSecond").getAsDouble())
                .isSorted();
        assertThat(json.has("phases")).isFalse();
    }

    @Test
    void anArrivalRateTooLowForOneSecondWindowsIsInconclusiveAndNotAFailedRecovery() throws IOException {
        final CliOutcome outcome = overload("--saturation", "1", "--request-limit", "8", "--measure", "5s");

        assertThat(outcome.exit()).isEqualTo(1);
        final JsonObject json = result();
        assertThat(json.get("verdict").getAsString()).isEqualTo("INCONCLUSIVE");
        assertThat(json.getAsJsonArray("inconclusiveReasons").toString()).contains("1초 창");
        assertThat(json.getAsJsonArray("violations")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "--saturation|100",
                "--request-limit|20",
                "--overload-rate|100%",
                "--overload-rate|1.5",
                "--measure|4s",
                "--measure|5500ms",
                "--load-model|open|--rate|50%",
                "--inflight|64"
            })
    void anOverloadThatCannotBeJudgedIsAConfigurationError(final String options) {
        final CliOutcome outcome = overload(options.split("\\|", -1));

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", options.split("\\|", -1)[0]);
        assertThat(Files.exists(dir.resolve("result.json"))).isFalse();
    }
}
