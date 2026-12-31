package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.support.load.Orchestrator.RunFailed;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

final class ChildProcess {
    private static final System.Logger LOGGER = System.getLogger(ChildProcess.class.getName());
    private static final String ERROR_DETAILS = "): ";
    private static final Duration EXIT_GRACE = Duration.ofSeconds(1);
    static final String SERVER_ROLE = "server";
    static final String LOADGEN_ROLE = "loadgen";

    private ChildProcess() {}

    record ServerSample(JsonObject resources, String closedJson) {}

    private static List<String> command(final RunConfig config, final String role, final List<String> args) {
        final List<String> command = new ArrayList<>();
        command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        if (config.tls) {
            command.addAll(LoadTls.jvmOptions());
        }
        if (config.soak && Objects.equals(role, SERVER_ROLE)) {

            command.add("-Dio.netty.leakDetection.level=" + config.leakDetection);
        }
        final Path profile = Paths.get(config.profileDir).toAbsolutePath().resolve(role + "-%p");
        if (config.jfr) {

            command.add("-Xlog:disable");
            command.add("-XX:StartFlightRecording=filename=" + profile + ".jfr,dumponexit=true,settings=profile");
        }
        if (config.asyncProfiler != null) {
            command.add("-agentpath:" + config.asyncProfiler + "=start,event=cpu,file=" + profile + ".html");
        }
        command.add("-cp");
        command.add(ToolDistribution.classPath());
        command.add(LoadCli.class.getName());
        command.add(role);
        command.addAll(args);
        return command;
    }

    static void requireShellSafe(final RunConfig config, final List<String> args) throws RunConfig.Invalid {
        for (final String role : List.of(SERVER_ROLE, LOADGEN_ROLE)) {
            Launch.requireShellSafe(command(config, role, args));
        }
    }

    static Process start(final RunConfig config, final String role, final int index, final List<String> args)
            throws IOException {
        if (config.jfr || config.asyncProfiler != null) {
            Files.createDirectories(Paths.get(config.profileDir));
        }
        return new ProcessBuilder(Launch.prefixed(config.launch, role, index, command(config, role, args)))
                .redirectInput(ProcessBuilder.Redirect.PIPE)
                .start();
    }

    static String awaitLine(
            final Process process,
            final Lines processLines,
            final StderrCapture err,
            final String prefix,
            final Duration limit,
            final String who)
            throws RunFailed, InterruptedException {
        final long deadline = System.nanoTime() + limit.toNanos();
        String line = processLines.poll(100);
        while (!Objects.equals(line, Lines.EOF) && System.nanoTime() < deadline) {
            if (line != null && line.startsWith(prefix)) {
                return line.substring(prefix.length());
            }
            line = processLines.poll(100);
        }
        throw failed(process, err, who + " 프로세스가 준비되지 않았다");
    }

    static RunFailed exited(final Process process, final StderrCapture err, final String who)
            throws InterruptedException {
        return failed(process, err, who + " 프로세스가 비정상 종료했다");
    }

    private static RunFailed failed(final Process process, final StderrCapture err, final String what)
            throws InterruptedException {
        process.waitFor(EXIT_GRACE);
        err.drain();
        return new RunFailed(what + "(종료 코드 " + exitCode(process) + ERROR_DETAILS + err.text());
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
    static ServerSample sampleServer(final Process server, final Lines serverLines, final StderrCapture serverErr)
            throws RunFailed, InterruptedException {
        try {
            server.getOutputStream().write("SAMPLE\n".getBytes(StandardCharsets.UTF_8));
            server.getOutputStream().flush();
        } catch (IOException e) {
            throw new RunFailed("서버 프로세스가 비정상 종료했다(종료 코드 " + exitCode(server) + ERROR_DETAILS + serverErr.text(), e);
        }
        final long limit = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String closedJson = "";
        while (System.nanoTime() < limit) {
            final String line = serverLines.poll(100);
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, Lines.EOF)) {
                break;
            }
            if (line.startsWith("CLOSED ")) {
                closedJson = line.substring("CLOSED ".length());
            }
            if (line.startsWith("SAMPLE ")) {
                return new ServerSample(
                        JsonParser.parseString(line.substring("SAMPLE ".length()))
                                .getAsJsonObject(),
                        closedJson);
            }
        }
        throw failed(server, serverErr, "서버 프로세스가 자원 표본에 답하지 않았다");
    }

    static final class Lines {
        static final String EOF = "\u0000EOF";
        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        Lines(final InputStream stream) {
            final Thread thread = new Thread(() -> {
                try (BufferedReader reader =
                        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line = reader.readLine();
                    while (line != null) {
                        queue.add(line);
                        line = reader.readLine();
                    }
                } catch (IOException failure) {
                    LOGGER.log(System.Logger.Level.DEBUG, "부하 자식 프로세스 표준 출력 읽기 실패", failure);
                }
                queue.add(EOF);
            });
            thread.setDaemon(true);
            thread.start();
        }

        @Nullable
        String poll(final long millis) throws InterruptedException {
            return queue.poll(millis, TimeUnit.MILLISECONDS);
        }
    }

    static void scheduleKill(final Process server, final Duration after) {
        final Thread killer = new Thread(() -> {
            try {
                Thread.sleep(after);
            } catch (InterruptedException e) {
                return;
            }
            server.destroyForcibly();
        });
        killer.setDaemon(true);
        killer.start();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    static void terminate(final @Nullable Process process) throws InterruptedException {
        if (process == null) {
            return;
        }
        try {
            process.getOutputStream().close();
        } catch (IOException failure) {
            LOGGER.log(System.Logger.Level.DEBUG, "부하 자식 프로세스 입력 종료 실패", failure);
        }
        if (!process.waitFor(Duration.ofSeconds(10))) {
            process.destroyForcibly();
            process.waitFor(Duration.ofSeconds(10));
        }
    }

    static String exitCode(final Process process) {
        return process.isAlive() ? "실행 중" : String.valueOf(process.exitValue());
    }
}
