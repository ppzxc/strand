package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LoadSoakVerdictTest {
    @TempDir
    Path dir;

    private CliOutcome execute(final String... args) {
        return CliOutcome.executeTo(dir.resolve("result.json"), CliOutcome.concat(args, "--plaintext"));
    }

    private JsonObject result() throws IOException {
        return CliOutcome.read(dir.resolve("result.json"));
    }

    @Test
    void aSoakWithFailedRequestsEndsWithOneAndKeepsTheWholeResult() throws IOException {
        final CliOutcome outcome = execute(
                "soak",
                "--duration",
                "3s",
                "--warmup",
                "500ms",
                "--rate",
                "50",
                "--request-limit",
                "1",
                "--server-delay",
                "500ms");

        assertThat(outcome.exit()).isEqualTo(1);
        final JsonObject json = result();
        VerdictAssert.agrees(json, outcome.exit());
        assertThat(CliOutcome.objects(json, "violations"))
                .extracting(violation -> violation.get("invariant").getAsString())
                .containsExactly("noFailure");
        assertThat(json.getAsJsonObject("load").get("errors").getAsLong()).isPositive();
        assertThat(json.keySet()).contains("metadata", "config", "series", "trend", "leaks", "machines");
    }

    @ParameterizedTest
    @CsvSource({"--plaintext,simple", "--leak-detection paranoid,paranoid"})
    void theServerRunsWithTheRequestedLeakDetectionAndTheResultNamesIt(final String option, final String level)
            throws IOException {
        final LauncherScripts scripts = new LauncherScripts(dir);
        final String[] soak = {"soak", "--transport", "netty", "--duration", "2s", "--warmup", "100ms", "--rate", "50"};

        final CliOutcome outcome = execute(CliOutcome.concat(
                CliOutcome.concat(soak, option.split(" ", -1)),
                "--server-launcher",
                scripts.launcher("server.sh", "echo \"$@\" > \"$0.args\"\nexec \"$@\"\n")));

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(scripts.recorded("server.sh.args")).contains("-Dio.netty.leakDetection.level=" + level + " ");
        assertThat(result().getAsJsonObject("leaks").get("detector").getAsString())
                .contains(level);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "soak|--rate|50000000|--duration|3s|--warmup|100ms",
                "soak|--rate|50000000|--duration|3s|--warmup|5s",
                "overload|--saturation|50000000|--request-limit|8|--measure|5s|--warmup|100ms"
            })
    void aRateTheLoadGeneratorCannotReachIsInconclusive(final String command) throws IOException {
        final CliOutcome outcome = execute(command.split("\\|", -1));

        assertThat(outcome.exit()).as(outcome.err()).isEqualTo(1);
        final JsonObject json = result();
        assertThat(json.get("verdict").getAsString()).isEqualTo("INCONCLUSIVE");
        assertThat(json.getAsJsonArray("inconclusiveReasons").toString()).contains("도착률");
        VerdictAssert.agrees(json, outcome.exit());
    }
}
