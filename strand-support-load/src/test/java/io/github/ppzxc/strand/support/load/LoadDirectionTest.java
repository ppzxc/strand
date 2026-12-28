package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LoadDirectionTest {
    private static final String IN_BYTES = "inBodyBytesPerSecond";
    private static final String OUT_BYTES = "outBodyBytesPerSecond";

    @TempDir
    Path dir;

    private JsonObject run(final String... args) throws IOException {
        final Path result = dir.resolve("result.json");
        final CliOutcome outcome = CliOutcome.executeTo(
                result,
                CliOutcome.concat(
                        new String[] {
                            "run", "--warmup", "200ms", "--measure", "800ms", "--repetitions", "1", "--plaintext"
                        },
                        args));
        assertThat(outcome.exit()).as(outcome.err()).isZero();
        return CliOutcome.read(result);
    }

    @ParameterizedTest
    @CsvSource({"16384,64,256.0", "64,16384,0.00390625", "4096,4096,1.0"})
    void bytesPerSecondFollowTheBodySizesOfEachDirection(
            final String requestBytes, final String responseBytes, final double inPerOut) throws IOException {
        final JsonObject json = run("--request-bytes", requestBytes, "--response-bytes", responseBytes);

        final JsonObject measurement = CliOutcome.firstMeasurement(json);
        assertThat(measurement.get("responses").getAsLong()).isPositive();
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("unknown").getAsLong()).isZero();
        assertThat(measurement.get(IN_BYTES).getAsDouble()
                        / measurement.get(OUT_BYTES).getAsDouble())
                .isCloseTo(inPerOut, within(inPerOut / 1000));
        assertThat(measurement.get(IN_BYTES).getAsDouble()
                        / measurement.get("throughputPerSecond").getAsDouble())
                .isCloseTo(Double.parseDouble(requestBytes), within(0.01));
        assertThat(json.getAsJsonObject("summary").has(OUT_BYTES)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nio", "netty"})
    void theLargestBodyThatFitsTheFrameLimitWorksBothWays(final String transport) throws IOException {
        final JsonObject measurement = CliOutcome.firstMeasurement(
                run("--transport", transport, "--body-bytes", "1048556", "--inflight", "2"));

        assertThat(measurement.get("responses").getAsLong()).isPositive();
        assertThat(measurement.get("errors").getAsLong()).isZero();
        assertThat(measurement.get("unknown").getAsLong()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"--body-bytes", "--request-bytes", "--response-bytes"})
    void aBodyThatCannotFitTheFrameLimitIsAConfigurationError(final String option) {
        final CliOutcome outcome = CliOutcome.execute("run", option, "1048557");

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", option);
    }

    @ParameterizedTest
    @ValueSource(strings = {"--request-bytes", "--response-bytes"})
    void oneSizeForBothCannotBeMixedWithASizePerDirection(final String option) {
        final CliOutcome outcome = CliOutcome.execute("run", "--body-bytes", "64", option, "128");

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", "--body-bytes", option);
    }

    @Test
    void theOldOptionsKeepEveryOldResultField() throws IOException {
        final JsonObject json = run("--body-bytes", "1024");

        assertThat(json.keySet()).contains("schemaVersion", "status", "metadata", "runs", "summary");
        assertThat(json.get("schemaVersion").getAsInt()).isEqualTo(1);
        final JsonObject config = json.getAsJsonObject("metadata").getAsJsonObject("config");
        assertThat(config.keySet())
                .contains(
                        "transport",
                        "loadgenTransport",
                        "binding",
                        "tls",
                        "plaintextControl",
                        "connections",
                        "bodyBytes",
                        "inflight",
                        "loadModel",
                        "warmupMillis",
                        "measureMillis",
                        "repetitions");
        assertThat(config.get("bodyBytes").getAsInt()).isEqualTo(1024);
        assertThat(CliOutcome.objects(json, "runs").get(0).keySet()).contains("measurement", "processes");
        final JsonObject measurement = CliOutcome.firstMeasurement(json);
        assertThat(measurement.keySet())
                .contains(
                        "requests",
                        "responses",
                        "errors",
                        "unknown",
                        "observationFailures",
                        "measureSeconds",
                        "throughputPerSecond",
                        "latencyMicros",
                        "latencyBasis",
                        "sendLagP99Micros",
                        "loadgenBottleneck",
                        "resources");
        assertThat(measurement.getAsJsonObject("latencyMicros").keySet())
                .containsExactlyInAnyOrder("p50", "p99", "p999", "max", "mean");
        assertThat(measurement.getAsJsonObject("resources").keySet()).contains("server", "loadgen");
    }

    @Test
    void theMatrixPlanCrossesDirectionsWithSizes() throws IOException {
        final Path plan = dir.resolve("plan.json");

        final CliOutcome outcome = CliOutcome.executeTo(
                plan,
                "matrix",
                "--plan",
                "--connections-list",
                "1",
                "--bodies-list",
                "1024,65536",
                "--transports",
                "nio",
                "--directions",
                "in,out,both");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(CliOutcome.objects(CliOutcome.read(plan), "cells"))
                .extracting(cell -> cell.get("direction").getAsString() + "/"
                        + cell.get("requestBytes").getAsInt() + "/"
                        + cell.get("responseBytes").getAsInt())
                .containsExactlyInAnyOrder(
                        "in/1024/64",
                        "out/64/1024",
                        "both/1024/1024",
                        "in/65536/64",
                        "out/64/65536",
                        "both/65536/65536");
    }

    @Test
    void theMatrixPlanWithoutDirectionsKeepsItsCells() throws IOException {
        final Path plan = dir.resolve("plan.json");

        final CliOutcome outcome = CliOutcome.executeTo(plan, "matrix", "--plan");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(CliOutcome.objects(CliOutcome.read(plan), "cells"))
                .hasSize(8)
                .allSatisfy(cell -> assertThat(cell.keySet())
                        .containsExactlyInAnyOrder("transport", "tls", "connections", "bodyBytes"));
    }

    @Test
    void aBadMatrixCellFailsBeforeAnythingIsMeasured() {
        final Path result = dir.resolve("matrix.json");

        final CliOutcome outcome = CliOutcome.executeTo(result, "matrix", "--bodies-list", "64,1048557");

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", "1048557");
        assertThat(result).doesNotExist();
    }

    @Test
    void anUnknownDirectionIsAConfigurationError() {
        final CliOutcome outcome = CliOutcome.execute("matrix", "--plan", "--directions", "in,sideways");

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("--directions", "sideways");
    }
}
