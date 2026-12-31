package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LoadInterruptedRunTest {
    @TempDir
    Path dir;

    private JsonObject interrupted(final String... args) throws IOException {
        final Path result = dir.resolve("result.json");
        final CliOutcome outcome = CliOutcome.executeTo(result, args);
        assertThat(outcome.exit()).isEqualTo(1);
        final JsonObject json = CliOutcome.read(result);
        assertThat(json.get("status").getAsString()).isEqualTo("FAILED");
        assertThat(outcome.err()).contains(json.get("failure").getAsString());
        assertThat(CliOutcome.execute("table", "--input", result.toString()).exit())
                .isEqualTo(2);
        return json;
    }

    private String serverThatStartsOnly(final int times) throws IOException {
        return new LauncherScripts(dir)
                .launcher(
                        "server.sh",
                        "echo x >> \"$0.count\"\n[ $(wc -l < \"$0.count\") -le " + times
                                + " ] || exit 9\nexec \"$@\"\n");
    }

    @Test
    void theFinishedRepetitionsAreKeptWhenALaterOneFails() throws IOException {
        final JsonObject json = interrupted(
                "run",
                "--plaintext",
                "--warmup",
                "100ms",
                "--measure",
                "500ms",
                "--repetitions",
                "3",
                "--server-launcher",
                serverThatStartsOnly(2));

        assertThat(CliOutcome.objects(json, "runs")).hasSize(2);
        assertThat(CliOutcome.firstMeasurement(json).get("responses").getAsLong())
                .isPositive();
    }

    @Test
    void theFinishedSearchStepsAreKeptWhenALaterStepFails() throws IOException {
        final JsonObject json = interrupted(
                "matrix",
                "--find-limit",
                "--transports",
                "nio",
                "--connections-list",
                "1",
                "--bodies-list",
                "64",
                "--search-warmup",
                "100ms",
                "--search-measure",
                "500ms",
                "--server-launcher",
                serverThatStartsOnly(2));

        final JsonObject cell = CliOutcome.objects(json, "cells").get(0);
        final JsonObject search = cell.getAsJsonObject("limitSearch");
        assertThat(search.get("found").getAsBoolean()).isFalse();
        assertThat(CliOutcome.objects(search, "steps"))
                .extracting(step -> step.get("inflight").getAsInt())
                .containsExactly(8, 16);
    }

    @Test
    void theFinishedScenariosAreKeptWhenALaterOneFails() throws IOException {
        final JsonObject json = interrupted(
                "matrix",
                "--transports",
                "nio",
                "--connections-list",
                "1",
                "--bodies-list",
                "64",
                "--warmup",
                "100ms",
                "--measure",
                "500ms",
                "--repetitions",
                "2",
                "--server-launcher",
                serverThatStartsOnly(3));

        final JsonObject cell = CliOutcome.objects(json, "cells").get(0);
        assertThat(CliOutcome.objects(cell.getAsJsonObject("closedLoop"), "runs"))
                .hasSize(2);
        assertThat(cell.getAsJsonObject("openLoop").keySet()).isEmpty();
        assertThat(CliOutcome.objects(cell.getAsJsonObject("interrupted"), "runs"))
                .hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"soak|--duration|20s|--rate|50", "overload|--saturation|100|--request-limit|20|--measure|20s"})
    void theServerSamplesAreKeptWhenTheServerDies(final String command) throws IOException {
        final JsonObject json = interrupted(CliOutcome.concat(
                command.split("\\|", -1),
                "--plaintext",
                "--warmup",
                "100ms",
                "--sample-interval",
                "200ms",
                "--chaos-kill-server-after",
                "4s"));

        assertThat(CliOutcome.objects(json.getAsJsonObject("series"), "server"))
                .hasSizeGreaterThan(1)
                .extracting(sample -> sample.get("rssBytes").getAsLong())
                .doesNotContain(0L);
        assertThat(json.keySet()).contains("kind", "metadata").doesNotContain("verdict");
    }

    @Test
    void aSoakKeepsTheOtherReportAndTheLeakCountWhenOneLoadGeneratorCutsItsReportOff() throws IOException {
        final JsonObject json = interrupted(
                "soak",
                "--plaintext",
                "--warmup",
                "100ms",
                "--duration",
                "1s",
                "--rate",
                "60",
                "--connections",
                "3",
                "--loadgens",
                "2",
                "--loadgen-launcher",
                new LauncherScripts(dir).launcher("loadgen.sh", """
                                case "$*" in
                                *"--connections 2"*) "$@" | sed -u 's/^{.*/{"responses":/' ;;
                                *) "$@" | while IFS= read -r line; do
                                    case "$line" in "{"*) sleep 2 ;; esac
                                    printf '%s\\n' "$line"
                                  done ;;
                                esac
                                """));

        assertThat(json.get("reportedLoadgens").getAsInt()).isEqualTo(1);
        assertThat(json.getAsJsonObject("reported").get("responses").getAsLong())
                .isBetween(19L, 21L);
        assertThat(json.getAsJsonObject("leaks").get("count").getAsLong()).isZero();
    }

    @Test
    void anOverloadKeepsTheLimitItWasRunAgainst() throws IOException {
        final JsonObject json = interrupted(
                "overload",
                "--saturation",
                "100",
                "--request-limit",
                "20",
                "--measure",
                "5s",
                "--plaintext",
                "--warmup",
                "100ms",
                "--chaos-kill-server-after",
                "3s");

        assertThat(json.getAsJsonObject("limit").toString())
                .isEqualTo("{\"throughputPerSecond\":100.0,\"requestLimitPerConnection\":20}");
        assertThat(json.getAsJsonObject("metadata")
                        .getAsJsonObject("config")
                        .get("loadModel")
                        .getAsString())
                .isEqualTo("open-loop");
        assertThat(CliOutcome.objects(json.getAsJsonObject("series"), "server"))
                .extracting(sample -> sample.get("phase").getAsString())
                .containsOnly("baseline");
    }

    @Test
    void theFinishedRepetitionIsKeptWhenALaterProcessCannotBeStarted() throws IOException {
        final Path launcher = Files.writeString(dir.resolve("once"), "#!/bin/sh\nrm \"$0\"\nexec \"$@\"\n");
        assertThat(launcher.toFile().setExecutable(true)).isTrue();

        final JsonObject json = interrupted(
                "run",
                "--plaintext",
                "--warmup",
                "100ms",
                "--measure",
                "500ms",
                "--repetitions",
                "2",
                "--server-launcher",
                launcher.toString());

        assertThat(CliOutcome.objects(json, "runs")).hasSize(1);
    }

    @Test
    void aClosedLoopWithoutASuccessIsKeptAlthoughNoRateCanBeDerived() throws IOException {
        final JsonObject json = interrupted(
                "matrix",
                "--transports",
                "nio",
                "--connections-list",
                "1",
                "--bodies-list",
                "64",
                "--warmup",
                "100ms",
                "--measure",
                "500ms",
                "--repetitions",
                "1",
                "--server-launcher",
                new LauncherScripts(dir)
                        .launcher(
                                "slow.sh",
                                "exec $(echo \"$@\" | sed 's/--server-delay 0ms/--server-delay 3000ms/')\n"));

        final JsonObject cell = CliOutcome.objects(json, "cells").get(0);
        assertThat(CliOutcome.objects(cell.getAsJsonObject("closedLoop"), "runs"))
                .hasSize(1);
    }
}
