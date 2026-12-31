package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LoadFailureTest {
    @TempDir
    Path dir;

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void requestsBeyondTheRequestLimitAreNotProcessedAndNeverUnknown(final String transport) throws IOException {
        final Path result = dir.resolve("result.json");

        final CliOutcome outcome = CliOutcome.executeTo(
                result,
                "run",
                "--transport",
                transport,
                "--loadgen-transport",
                transport,
                "--load-model",
                "open",
                "--rate",
                "100",
                "--request-limit",
                "2",
                "--server-delay",
                "500ms",
                "--warmup",
                "100ms",
                "--measure",
                "2s",
                "--repetitions",
                "1",
                "--plaintext");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final JsonObject json = CliOutcome.read(result);
        assertThat(json.getAsJsonObject("metadata")
                        .getAsJsonObject("config")
                        .get("requestLimitPerConnection")
                        .getAsInt())
                .isEqualTo(2);
        final JsonObject measurement = CliOutcome.firstMeasurement(json);
        final JsonObject failures = measurement.getAsJsonObject("failures");
        final long rejected = failures.get("localLimit").getAsLong();
        assertThat(rejected).isGreaterThan(100);
        assertThat(failures.get("unknown").getAsLong()).isZero();
        assertThat(failures.get("other").getAsLong()).isZero();
        assertThat(measurement.get("errors").getAsLong())
                .isEqualTo(rejected + failures.get("notProcessed").getAsLong());
        assertThat(measurement.get("requests").getAsLong())
                .isEqualTo(measurement.get("responses").getAsLong()
                        + measurement.get("errors").getAsLong());
        assertThat(measurement.get("observationFailures").getAsLong()).isZero();
        assertThat(measurement.get("outstanding").getAsLong()).isZero();
        assertThat(measurement.get("connectionsEnded").getAsLong()).isZero();
        assertThat(measurement.getAsJsonObject("connectionEnds").size()).isZero();
    }

    @Test
    void theResultTellsWhyAndByWhomAConnectionWasEnded() throws IOException {
        final String pauseAfterStart = """
                mkfifo "$0.$$"
                "$@" < "$0.$$" &
                loadgen=$!
                exec 3> "$0.$$"
                read -r start
                echo "$start" >&3
                sleep 1
                kill -STOP $loadgen
                sleep 0.9
                kill -CONT $loadgen
                wait $loadgen
                """;
        final Path result = dir.resolve("result.json");

        final CliOutcome outcome = CliOutcome.executeTo(
                result,
                "run",
                "--load-model",
                "open",
                "--rate",
                "20",
                "--connections",
                "2",
                "--idle-ping",
                "200ms",
                "--ack-timeout",
                "200ms",
                "--warmup",
                "100ms",
                "--measure",
                "5s",
                "--repetitions",
                "1",
                "--plaintext",
                "--loadgens",
                "2",
                "--loadgen-launcher",
                new LauncherScripts(dir).launcher("paused.sh", pauseAfterStart));

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final JsonObject measurement = CliOutcome.firstMeasurement(CliOutcome.read(result));
        assertThat(measurement.get("connectionsEnded").getAsLong()).isEqualTo(2);
        assertThat(measurement.getAsJsonObject("connectionEnds").toString()).isEqualTo("{\"ERROR_CLOSE:6:PEER\":2}");
    }
}
