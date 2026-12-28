package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LoadLimitSearchTest {
    private static final String THROUGHPUT = "throughputPerSecond";

    @TempDir
    Path dir;

    private static CliOutcome matrix(final Path result, final String bodyBytes, final String... more) {
        return CliOutcome.executeTo(
                result,
                CliOutcome.concat(
                        CliOutcome.concat(new String[] {"matrix"}, more),
                        "--find-limit",
                        "--connections-list",
                        "1",
                        "--bodies-list",
                        bodyBytes,
                        "--transports",
                        "nio",
                        "--directions",
                        "out",
                        "--search-warmup",
                        "500ms",
                        "--search-measure",
                        "1500ms",
                        "--warmup",
                        "500ms",
                        "--measure",
                        "1500ms",
                        "--repetitions",
                        "1"));
    }

    private static List<Integer> inflights(final JsonObject search) {
        return CliOutcome.objects(search, "steps").stream()
                .map(step -> step.get("inflight").getAsInt())
                .toList();
    }

    @Test
    void aSearchThatMeetsTheBodyCapGivesTheReasonInsteadOfALimit() throws IOException {
        final Path result = dir.resolve("matrix.json");

        final CliOutcome outcome = matrix(
                result, "1048556", "--loadgen-launcher", new LauncherScripts(dir).reporting("idle.sh", 0.1, 4, "0-3"));

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out()).contains("| 판정 불가 |", "같은 머신에 있었다");
        final JsonObject cell =
                CliOutcome.objects(CliOutcome.read(result), "cells").get(0);
        final JsonObject search = cell.getAsJsonObject("limitSearch");
        givesTheReasonAlone(cell);
        assertThat(search.get("reason").getAsString()).contains("32MiB");
        assertThat(inflights(search)).containsExactly(8, 16);
    }

    @Test
    void theStepWithTheHighestThroughputIsMeasuredAgainAsTheLimit() throws IOException {
        final Path result = dir.resolve("matrix.json");

        final CliOutcome outcome = matrix(result, "131008");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final JsonObject cell =
                CliOutcome.objects(CliOutcome.read(result), "cells").get(0);
        final JsonObject search = cell.getAsJsonObject("limitSearch");
        assertThat(inflights(search))
                .containsExactlyElementsOf(
                        IntStream.range(0, search.getAsJsonArray("steps").size())
                                .mapToObj(step -> 8 << step)
                                .toList());
        assertThat(cell)
                .satisfiesAnyOf(
                        LoadLimitSearchTest::measuresTheFastestStepAgain, LoadLimitSearchTest::givesTheReasonAlone);
    }

    private static void measuresTheFastestStepAgain(final JsonObject cell) {
        final JsonObject search = cell.getAsJsonObject("limitSearch");
        assertThat(search.get("found").getAsBoolean()).isTrue();
        final int fastest = CliOutcome.objects(search, "steps").stream()
                .max(Comparator.comparingDouble(step -> step.get(THROUGHPUT).getAsDouble()))
                .orElseThrow()
                .get("inflight")
                .getAsInt();
        final JsonObject closed = cell.getAsJsonObject("closedLoop");
        assertThat(search.get("inflight").getAsInt()).isEqualTo(fastest);
        assertThat(closed.getAsJsonObject("config").get("inflight").getAsInt()).isEqualTo(fastest);
        assertThat(search.get(THROUGHPUT).getAsDouble())
                .isEqualTo(closed.getAsJsonObject("summary")
                        .getAsJsonObject(THROUGHPUT)
                        .get("median")
                        .getAsDouble());
        assertThat(cell.getAsJsonObject("openLoop").keySet()).containsExactlyInAnyOrder("50", "80");
    }

    private static void givesTheReasonAlone(final JsonObject cell) {
        final JsonObject search = cell.getAsJsonObject("limitSearch");
        assertThat(search.get("found").getAsBoolean()).isFalse();
        assertThat(search.get("reason").getAsString()).isNotBlank();
        assertThat(cell.keySet()).doesNotContain("closedLoop", "openLoop");
    }
}
