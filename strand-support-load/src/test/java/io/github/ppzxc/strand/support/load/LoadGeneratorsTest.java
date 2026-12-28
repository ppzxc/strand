package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LoadGeneratorsTest {
    private static final String LATENCY = "latencyMicros";

    @TempDir
    Path dir;

    private JsonObject openRun(final String... args) throws IOException {
        final Path result = dir.resolve("result.json");
        final CliOutcome outcome = CliOutcome.executeTo(
                result,
                CliOutcome.concat(
                        new String[] {
                            "run",
                            "--load-model",
                            "open",
                            "--rate",
                            "100",
                            "--connections",
                            "3",
                            "--warmup",
                            "500ms",
                            "--measure",
                            "3s",
                            "--repetitions",
                            "1"
                        },
                        args));
        assertThat(outcome.exit()).as(outcome.err()).isZero();
        return CliOutcome.objects(CliOutcome.read(result), "runs").get(0);
    }

    private static long percentile(final JsonObject json, final String name) {
        return json.getAsJsonObject(LATENCY).get(name).getAsLong();
    }

    @Test
    void theTotalsAreTheSumOfEveryLoadGenerator() throws IOException {
        final LauncherScripts scripts = new LauncherScripts(dir);

        final JsonObject run = openRun(
                "--loadgen-launcher",
                scripts.launcher("first.sh", LauncherScripts.RECORD_PID),
                "--loadgen-launcher",
                scripts.launcher("second.sh", LauncherScripts.RECORD_PID));

        final List<JsonObject> loadgens = CliOutcome.objects(run, "loadgens");
        assertThat(loadgens).hasSize(2);
        assertThat(loadgens)
                .extracting(loadgen -> loadgen.get("connections").getAsInt())
                .containsExactly(2, 1);
        assertThat(loadgens)
                .extracting(loadgen -> loadgen.get("pid").getAsString())
                .containsExactly(scripts.recorded("first.sh.pid"), scripts.recorded("second.sh.pid"));
        final JsonObject measurement = run.getAsJsonObject("measurement");
        for (final String count : List.of("requests", "responses", "errors", "unknown", "outstanding")) {
            assertThat(measurement.get(count).getAsLong())
                    .as(count)
                    .isEqualTo(loadgens.stream()
                            .mapToLong(loadgen -> loadgen.get(count).getAsLong())
                            .sum());
        }
        assertThat(measurement.get("requests").getAsLong()).isBetween(298L, 302L);
        assertThat(CliOutcome.objects(run.getAsJsonObject("machines"), "loadgens"))
                .hasSize(2);
        scripts.assertGone("first.sh");
        scripts.assertGone("second.sh");
    }

    @Test
    void percentilesComeFromTheMergedDistributionWhenOneLoadGeneratorIsLate() throws IOException {
        final JsonObject run = openRun("--loadgens", "2", "--chaos-slow-loadgen", "600ms", "--plaintext");

        final JsonObject merged = run.getAsJsonObject("measurement");
        final List<JsonObject> loadgens = CliOutcome.objects(run, "loadgens");
        assertThat(percentile(loadgens.get(1), "p50")).isGreaterThanOrEqualTo(599_000);
        assertThat(percentile(merged, "p99")).isGreaterThanOrEqualTo(599_000);
        assertThat(percentile(merged, "p50")).isLessThan(300_000);
        assertThat(loadgens.get(1).get("loadgenBottleneck").getAsBoolean()).isTrue();
        assertThat(merged.get("loadgenBottleneck").getAsBoolean()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"0,0,true", "0,1,false"})
    void onlyLoadGeneratorsOnTheSameCoresAddUpTheirCpu(
            final String firstCores, final String secondCores, final boolean saturated) throws IOException {
        final LauncherScripts scripts = new LauncherScripts(dir);

        final JsonObject run = openRun(
                "--plaintext",
                "--loadgen-launcher",
                scripts.launcher("first.sh", halfACoreOn(firstCores)),
                "--loadgen-launcher",
                scripts.launcher("second.sh", halfACoreOn(secondCores)));

        assertThat(run.getAsJsonObject("measurement").get("loadgenCpuSaturated").getAsBoolean())
                .isEqualTo(saturated);
    }

    private static String halfACoreOn(final String cores) {
        return "\"$@\" | sed -u 's/\"cpuCores\":[^,}]*/\"cpuCores\":0.5/; s/\"cores\":[0-9]*/\"cores\":1/; "
                + "s/\"allowedCores\":\"[^\"]*\"/\"allowedCores\":\"" + cores + "\"/'\n";
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "--connections|1|--loadgens|2",
                "--connections|2|--loadgens|1|--loadgen-launcher|env|--loadgen-launcher|env",
                "--connections|2|--loadgens|0"
            })
    void loadGeneratorsThatCannotShareTheConnectionsAreAConfigurationError(final String options) {
        final CliOutcome outcome =
                CliOutcome.execute(CliOutcome.concat(new String[] {"run"}, options.split("\\|", -1)));

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", "--loadgens");
    }
}
