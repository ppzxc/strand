package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LoadLauncherTest {
    private static final String RECORD_ALL = """
            echo "$@" > "$0.command"
            mkfifo "$0.fifo"
            exec 3<&0
            tee "$0.input" <&3 > "$0.fifo" &
            exec "$@" < "$0.fifo" 3<&-
            """;
    private static final String SERVER_LAUNCHER = "--server-launcher";
    private static final String LOADGEN_LAUNCHER = "--loadgen-launcher";

    @TempDir
    Path dir;

    private LauncherScripts scripts;

    @BeforeEach
    void prepareScripts() {
        scripts = new LauncherScripts(dir);
    }

    private CliOutcome run(final String... args) {
        return CliOutcome.executeTo(
                dir.resolve("result.json"),
                CliOutcome.concat(
                        new String[] {"run", "--warmup", "200ms", "--measure", "800ms", "--repetitions", "1"}, args));
    }

    @Test
    void launchersRunBothRolesAndEveryProcessIsGoneAfterwards() throws IOException {
        final CliOutcome outcome = run(
                SERVER_LAUNCHER, scripts.launcher("server.sh", LauncherScripts.RECORD_PID),
                LOADGEN_LAUNCHER, scripts.launcher("loadgen.sh", LauncherScripts.RECORD_PID));

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final JsonObject run = CliOutcome.objects(CliOutcome.read(dir.resolve("result.json")), "runs")
                .get(0);
        assertThat(run.getAsJsonObject("measurement").get("responses").getAsLong())
                .isPositive();
        assertThat(run.getAsJsonObject("processes").get("server").getAsString())
                .isEqualTo(scripts.recorded("server.sh.pid"));
        assertThat(run.getAsJsonObject("processes").get("loadgen").getAsString())
                .isEqualTo(scripts.recorded("loadgen.sh.pid"));
        scripts.assertGone("server.sh");
        scripts.assertGone("loadgen.sh");
        assertThat(run.get("sharedHost").getAsBoolean()).isTrue();
        final JsonObject machines = run.getAsJsonObject("machines");
        assertThat(machines.getAsJsonObject("server").keySet()).containsExactlyInAnyOrder("jdk", "os", "cores");
        assertThat(CliOutcome.objects(machines, "loadgens"))
                .singleElement()
                .satisfies(
                        loadgen -> assertThat(loadgen.get("cores").getAsInt()).isPositive());
    }

    @Test
    void thePrivateKeyReachesOnlyTheServerAndOnlyThroughItsInput() throws IOException, CertificateException {
        final CliOutcome outcome = run(
                SERVER_LAUNCHER, scripts.launcher("server.sh", RECORD_ALL),
                LOADGEN_LAUNCHER, scripts.launcher("loadgen.sh", RECORD_ALL));

        assertThat(outcome.exit()).as(outcome.err()).isZero();
        final String keyStore =
                scripts.recorded("server.sh.input").lines().findFirst().orElseThrow();
        final List<String> loadgenInput =
                scripts.recorded("loadgen.sh.input").lines().toList();
        assertThat(keyStore).hasSizeGreaterThan(1000);
        assertThat(loadgenInput).hasSize(2).doesNotContain(keyStore);
        assertThat(CertificateFactory.getInstance("X.509")
                        .generateCertificate(
                                new ByteArrayInputStream(Base64.getDecoder().decode(loadgenInput.get(0))))
                        .getType())
                .isEqualTo("X.509");
        for (final String visible : List.of(
                scripts.recorded("server.sh.command"),
                scripts.recorded("loadgen.sh.command"),
                scripts.recorded("result.json"),
                outcome.out(),
                outcome.err())) {
            assertThat(visible).doesNotContain(keyStore).doesNotContain(".p12");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdk", "tool"})
    void aMachineWithAnotherJdkOrToolGetsNoKeyAndEndsTheRun(final String different) throws IOException {
        final CliOutcome outcome = run(
                SERVER_LAUNCHER,
                scripts.launcher(
                        "server.sh",
                        "\"$@\" < /dev/null 2> /dev/null | grep HELLO | sed 's/\"" + different
                                + "\":\"/&another /'\ncat > \"$0.input\"\n"));

        assertThat(outcome.exit()).isEqualTo(1);
        assertThat(outcome.err()).contains("실행 실패", "다르다", "another ");
        assertThat(scripts.recorded("server.sh.input")).isEmpty();
        assertThat(dir.resolve("result.json")).doesNotExist();
    }

    @Test
    @Timeout(60)
    void aToolStartedWithARelativeClassPathThroughALinkMeetsItsOwnChildren() throws IOException, InterruptedException {
        final Path target = Files.createDirectories(dir.resolve("deep/nested")).toRealPath();
        Files.createSymbolicLink(dir.resolve("link"), target);
        final String relative = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator, -1))
                .map(entry -> "link/../"
                        + target.relativize(Path.of(entry).toAbsolutePath())
                                .toString()
                                .substring(3))
                .collect(Collectors.joining(File.pathSeparator));
        final Process tool = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        relative,
                        LoadCli.class.getName(),
                        "run",
                        "--plaintext",
                        "--warmup",
                        "200ms",
                        "--measure",
                        "300ms",
                        "--repetitions",
                        "1")
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(dir.resolve("tool.txt").toFile())
                .start();

        assertThat(tool.waitFor()).as(scripts.recorded("tool.txt")).isZero();
    }

    @Test
    void aLauncherThatFailsShowsItsExitCodeAndItsErrorText() throws IOException {
        final CliOutcome outcome = run(
                "--plaintext",
                LOADGEN_LAUNCHER,
                scripts.launcher("refused.sh", "exec >&-\nsleep 0.5\necho 'Connection refused' >&2\nexit 255\n"));

        assertThat(outcome.exit()).isEqualTo(1);
        assertThat(outcome.err()).contains("부하 생성기", "종료 코드 255", "Connection refused");
    }

    @Test
    void theServerIsGoneWhenALoadGeneratorCannotStart() throws IOException {
        final CliOutcome outcome = run(
                SERVER_LAUNCHER, scripts.launcher("server.sh", LauncherScripts.RECORD_PID), LOADGEN_LAUNCHER, "false");

        assertThat(outcome.exit()).isEqualTo(1);
        assertThat(outcome.err()).contains("실행 실패", "부하 생성기");
        assertThat(dir.resolve("result.json")).doesNotExist();
        scripts.assertGone("server.sh");
    }

    @Test
    void aLoadGeneratorStopsByItselfWhenItsInputCloses() throws IOException {
        final String cutAfterStart = "head -n 1 | sh \"$0.child\" \"$@\"\n";
        Files.writeString(dir.resolve("loadgen.sh.child"), LauncherScripts.RECORD_PID);

        final CliOutcome outcome =
                run("--plaintext", "--measure", "40s", LOADGEN_LAUNCHER, scripts.launcher("loadgen.sh", cutAfterStart));

        assertThat(outcome.exit()).isEqualTo(1);
        assertThat(dir.resolve("result.json")).doesNotExist();
        scripts.assertGone("loadgen.sh.child");
    }

    @Test
    @Timeout(60)
    void anInterruptedRunLeavesNoProcessBehind() throws IOException, InterruptedException {
        final String server = scripts.launcher("server.sh", LauncherScripts.RECORD_PID);
        final String loadgen = scripts.launcher("loadgen.sh", LauncherScripts.RECORD_PID);
        try (ExecutorService runs = Executors.newSingleThreadExecutor()) {
            runs.execute(() -> run("--measure", "60s", SERVER_LAUNCHER, server, LOADGEN_LAUNCHER, loadgen));
            scripts.awaitFile("loadgen.sh.pid");

            runs.shutdownNow();

            assertThat(runs.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(dir.resolve("result.json")).doesNotExist();
        scripts.assertGone("server.sh");
        scripts.assertGone("loadgen.sh");
    }
}
