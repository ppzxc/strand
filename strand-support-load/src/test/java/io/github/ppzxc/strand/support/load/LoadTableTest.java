package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LoadTableTest {
    private static final String MEASURED_CELL = """
            {"transport":"nio","tls":true,"connections":100,"bodyBytes":1024,"errors":0,"unknown":2%s,\
             "closedLoop":{"runs":[{"sharedHost":%s,"measurement":{}}],"summary":{\
               "throughputPerSecond":{"median":5000,"min":4000,"max":6000},\
               "inBodyBytesPerSecond":{"median":5242880},"outBodyBytesPerSecond":{"median":1572864}}},\
             "openLoop":{\
               "50":{"runs":[{"measurement":{"loadgenBottleneck":false}}],"summary":{"latencyMicros":{"p50":{"median":10},"p99":{"median":20},"p999":{"median":30}}}},\
               "80":{"runs":[{"measurement":{"loadgenBottleneck":%s}}],"summary":{"latencyMicros":{"p50":{"median":40},"p99":{"median":50},"p999":{"median":60}}}}}}\
            """;
    private static final String SHARED_HOST = "같은 머신";

    @TempDir
    Path dir;

    private CliOutcome table(final String json) throws IOException {
        final Path input = dir.resolve("input.json");
        Files.writeString(input, json);
        return CliOutcome.execute("table", "--input", input.toString());
    }

    @Test
    void anOverloadShowsEveryPhaseTheRecoveryTimeAndTheVerdict() throws IOException {
        final CliOutcome outcome = table("""
                {"status":"OK","kind":"overload","runs":[{"sharedHost":true}],
                 "phases":[
                  {"name":"baseline","rateTargetPerSecond":500,"throughputPerSecond":499.6,
                   "throughputRatioToLimit":0.4996,"latencyMicros":{"p99":1200},
                   "failures":{"localLimit":0,"notProcessed":0,"unknown":0,"other":0},
                   "server":{"rssBytes":104857600,"peakRssBytes":209715200}},
                  {"name":"overload","rateTargetPerSecond":1100,"throughputPerSecond":900,
                   "throughputRatioToLimit":0.9,"latencyMicros":{"p99":70000},
                   "failures":{"localLimit":11,"notProcessed":22,"unknown":33,"other":44},
                   "server":{"rssBytes":314572800,"peakRssBytes":419430400}}],
                 "recovery":{"recovered":true,"seconds":3,"baselineP99Micros":1200,"p99LimitMicros":2400},
                 "verdict":"VIOLATED","inconclusiveReasons":[],
                 "violations":[{"invariant":"noUnknown","detail":"연결이 유지되는 동안 결과 모름 33건"}]}
                """);

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out())
                .contains(
                        "| baseline | 500 | 500 | 50% | 1200 | 0 | 0 | 0 | 0 | 200 | 100 |",
                        "| overload | 1100 | 900 | 90% | 70000 | 11 | 22 | 33 | 44 | 400 | 300 |",
                        "회복 시간: 3초",
                        "판정: 위반",
                        "연결이 유지되는 동안 결과 모름 33건",
                        SHARED_HOST);
    }

    @Test
    void anOverloadThatNeverRecoveredSaysSo() throws IOException {
        final CliOutcome outcome = table("""
                {"status":"OK","kind":"overload","runs":[{"sharedHost":false}],"phases":[],
                 "recovery":{"recovered":false,"baselineP99Micros":1200,"p99LimitMicros":2400},
                 "verdict":"VIOLATED","inconclusiveReasons":[],"violations":[]}
                """);

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out()).contains("회복하지 못함").doesNotContain(SHARED_HOST);
    }

    @Test
    void anOverloadWithoutALimitShowsOnlyTheReason() throws IOException {
        final CliOutcome outcome = table("""
                {"status":"OK","kind":"overload","verdict":"INCONCLUSIVE",
                 "inconclusiveReasons":["한계를 찾지 못했다"],"violations":[]}
                """);

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out()).contains("판정: 판정 불가", "한계를 찾지 못했다").doesNotContain("|");
    }

    @Test
    void aDirectionMatrixShowsTheDirectionTheLimitAndBytesPerDirection() throws IOException {
        final String withDirection = ",\"direction\":\"out\",\"limitSearch\":{\"found\":true,\"inflight\":64}";
        final CliOutcome outcome =
                table("{\"status\":\"OK\",\"cells\":[" + MEASURED_CELL.formatted(withDirection, true, true) + ",{"
                        + "\"transport\":\"netty\",\"tls\":true,\"connections\":1,\"bodyBytes\":64,\"errors\":0,"
                        + "\"unknown\":0,\"direction\":\"in\",\"limitSearch\":{\"found\":false}}]}");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out())
                .contains(
                        "| nio | on | 100 | 1024 | out | 64 | 5000 [4000–6000] | 5.0 | 1.5 "
                                + "| 10 / 20 / 30 | 40 / 50 / 60 (판정 불가) | 0 | 2 |",
                        "| netty | on | 1 | 64 | in | - | 판정 불가 | - | - | - | - | 0 | 0 |",
                        SHARED_HOST);
    }

    @Test
    void aMatrixWithoutDirectionsKeepsItsOldTable() throws IOException {
        final CliOutcome outcome =
                table("{\"status\":\"OK\",\"cells\":[" + MEASURED_CELL.formatted("", true, false) + "]}");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        assertThat(outcome.out())
                .isEqualTo("| transport | tls | conns | body(B) | throughput/s median [min–max] "
                        + "| @50% p50/p99/p99.9 µs | @80% p50/p99/p99.9 µs | errors | unknown |\n"
                        + "|---|---|---|---|---|---|---|---|---|\n"
                        + "| nio | on | 100 | 1024 | 5000 [4000–6000] | 10 / 20 / 30 | 40 / 50 / 60 | 0 | 2 |\n");
    }

    @Test
    void aResultThatHasNoTableIsAConfigurationError() throws IOException {
        final CliOutcome outcome = table("{\"status\":\"OK\",\"kind\":\"soak\",\"runs\":[]}");

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", "soak");
    }

    @Test
    void theUsageTextNamesTheCommandsAndTheReadme() {
        final CliOutcome outcome = CliOutcome.execute();

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err())
                .contains("run", "matrix", "overload", "soak", "stall", "table", "strand-support-load/README.md");
    }
}
