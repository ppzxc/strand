package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.load.Orchestrator.RunFailed;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason = "The load runner reads child output and schedules forced shutdown on helper threads.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ChildProcess {
    private static final System.Logger LOGGER = System.getLogger(ChildProcess.class.getName());
    private static final String ERROR_DETAILS = "): ";
    private static final String SERVER_ROLE = "server";
    private static final Duration STARTUP_LIMIT = Duration.ofSeconds(60);

    private ChildProcess() {}

    record ServerSample(JsonObject resources, String closedJson) {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The command list is built after role and run configuration are available.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Process start(final RunConfig config, final List<String> role, final List<String> args) throws IOException {
        final List<String> command = new ArrayList<>();
        command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        if (config.tls) {
            command.addAll(LoadTls.jvmOptions());
        }
        final String roleName = role.get(0);
        if (config.soak && Objects.equals(roleName, SERVER_ROLE)) {

            command.add("-Dio.netty.leakDetection.level=paranoid");
        }
        if (config.jfr) {

            command.add("-Xlog:disable");
            command.add("-XX:StartFlightRecording=filename=" + Paths.get(config.profileDir, roleName + "-%p.jfr")
                    + ",dumponexit=true,settings=profile");
        }
        if (config.asyncProfiler != null) {
            command.add("-agentpath:" + config.asyncProfiler + "=start,event=cpu,file="
                    + Paths.get(config.profileDir, roleName + "-%p.html"));
        }
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(LoadCli.class.getName());
        command.addAll(role);
        command.addAll(args);
        return new ProcessBuilder(command)
                .redirectInput(ProcessBuilder.Redirect.PIPE)
                .start();
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int awaitReady(final Process server, final Lines serverLines, final StderrCapture serverErr)
            throws RunFailed, InterruptedException {
        final long limit = System.nanoTime() + STARTUP_LIMIT.toNanos();
        while (System.nanoTime() < limit) {
            final String line = serverLines.poll(100);
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, Lines.EOF)) {
                break;
            }
            if (line.startsWith("READY ")) {
                return Integer.parseInt(line.substring("READY ".length()).trim());
            }
        }
        throw new RunFailed("서버 프로세스가 준비되지 않았다(종료 코드 " + exitCode(server) + ERROR_DETAILS + serverErr.text());
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "A server sample response is parsed after its process writes the response line.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "Process exposes its control channel through getOutputStream; this method sends and reads one sample request.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
        throw new RunFailed("서버 프로세스가 자원 표본에 답하지 않았다(종료 코드 " + exitCode(server) + ERROR_DETAILS + serverErr.text());
    }

    static final class Lines {
        static final String EOF = "\u0000EOF";
        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
        @PolicyException(
                rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                reason =
                        "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The timer thread is initialized when its delayed action is created.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "Process exposes its control channel through getOutputStream; this method closes it before waiting for child exit.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
