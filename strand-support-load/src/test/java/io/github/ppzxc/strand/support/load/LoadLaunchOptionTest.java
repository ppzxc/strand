package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LoadLaunchOptionTest {
    @TempDir
    Path dir;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "run|--server-host|0.0.0.0",
                "run|--server-host|::",
                "soak|--server-host|0.0.0.0",
                "matrix|--server-host|0.0.0.0",
                "run|--server-host|192.0.2.1|--plaintext",
                "matrix|--server-host|192.0.2.1|--extended",
                "run|--jfr|--profile-dir|with space",
                "run|--jfr|--profile-dir|semi;colon",
                "run|--jfr|--profile-dir|dollar$HOME",
                "run|--jfr|--profile-dir|star*",
                "run|--jfr|--profile-dir|quote'",
                "run|--chaos-kill-server-after|1s",
                "run|--load-model|open|--rate|1|--phases|semi;colon:1:1000",
                "run|--body-bytes|1048557",
                "run|--leak-detection|paranoid",
                "soak|--leak-detection|disabled",
                "stall|--max-wait|1s"
            })
    void aLaunchThatCannotBeSafeIsAConfigurationErrorBeforeAnyProcessStarts(final String command) throws IOException {
        final Path started = dir.resolve("started");
        final Path script = Files.writeString(dir.resolve("launcher.sh"), "touch " + started + "\nexec \"$@\"\n");

        final CliOutcome outcome = CliOutcome.execute(Stream.concat(
                        Stream.of(command.split("\\|", -1)),
                        Stream.of("--server-launcher", "sh " + script, "--loadgen-launcher", "sh " + script))
                .toArray(String[]::new));

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류");
        assertThat(started).doesNotExist();
    }

    @ParameterizedTest
    @CsvSource({"--server-launcher,' '", "--loadgen-launcher,' '", "--loadgen-launcher,'env\n'"})
    void aBlankLauncherIsAConfigurationError(final String option, final String launcher) {
        final CliOutcome outcome = CliOutcome.execute("run", "--connections", "2", option, launcher);

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", option);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad:1:-1000", "bad:1:0", "bad:0:1000", "bad:NaN:1000", "bad:Infinity:1000"})
    void aPhaseWithoutAPositiveRateAndLengthIsAConfigurationError(final String phase) {
        final CliOutcome outcome = CliOutcome.execute("run", "--load-model", "open", "--rate", "1", "--phases", phase);

        assertThat(outcome.exit()).isEqualTo(2);
        assertThat(outcome.err()).contains("설정 오류", "--phases");
    }

    @ParameterizedTest
    @CsvSource({"nio,127.0.0.2", "netty,127.0.0.2"})
    void theServerListensOnTheGivenAddressAndItsCertificateCoversIt(final String transport, final String address)
            throws IOException {
        final Path result = dir.resolve("result.json");

        final CliOutcome outcome = CliOutcome.executeTo(
                result,
                "run",
                "--server-host",
                address,
                "--transport",
                transport,
                "--loadgen-transport",
                transport,
                "--warmup",
                "200ms",
                "--measure",
                "800ms",
                "--repetitions",
                "1");

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final JsonObject measurement = CliOutcome.firstMeasurement(CliOutcome.read(result));
        assertThat(measurement.get("responses").getAsLong()).isPositive();
        assertThat(measurement.getAsJsonObject("negotiatedTls").get("protocol").getAsString())
                .isEqualTo("TLSv1.3");
    }
}
