package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.support.load.Orchestrator.RunFailed;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class Child {
    private static final System.Logger LOGGER = System.getLogger(Child.class.getName());

    private static final Duration HELLO_LIMIT = Duration.ofMinutes(1);
    private static final Duration READY_LIMIT = Duration.ofMinutes(5);

    final Process process;
    final StderrCapture err;
    private final String who;
    private final BufferedWriter input;
    private final ChildProcess.Lines lines;

    record Ready(JsonObject machine, int port) {}

    private Child(final String who, final Process process) {
        this.who = who;
        this.process = process;
        this.err = new StderrCapture(process.getErrorStream());
        this.input = process.outputWriter(StandardCharsets.UTF_8);
        this.lines = new ChildProcess.Lines(process.getInputStream());
    }

    static Child start(final RunConfig config, final String role, final int index, final List<String> args)
            throws IOException {
        return new Child(
                Objects.equals(role, ChildProcess.SERVER_ROLE) ? "서버" : "부하 생성기",
                ChildProcess.start(config, role, index, args));
    }

    Ready awaitReady(final @Nullable String key) throws RunFailed, IOException, InterruptedException {
        final JsonObject machine = JsonParser.parseString(
                        ChildProcess.awaitLine(process, lines, err, LoadControl.HELLO, HELLO_LIMIT, who))
                .getAsJsonObject();
        Machine.requireSameTool(machine, who);
        if (key != null) {
            send(key);
        }
        final String port = ChildProcess.awaitLine(process, lines, err, LoadControl.READY, READY_LIMIT, who);
        return new Ready(machine, Integer.parseInt(port.trim()));
    }

    void send(final String line) throws IOException {
        input.write(line);
        input.newLine();
        input.flush();
    }

    @Nullable
    String poll(final long millis) throws InterruptedException {
        return lines.poll(millis);
    }

    ChildProcess.ServerSample sample() throws RunFailed, InterruptedException {
        return ChildProcess.sampleServer(process, lines, err);
    }

    void requireRunning() throws RunFailed, InterruptedException {
        if (!process.isAlive()) {
            throw ChildProcess.exited(process, err, who);
        }
    }

    void requireNormalExit() throws RunFailed, InterruptedException {
        if (!process.waitFor(Duration.ofSeconds(10)) || process.exitValue() != 0) {
            throw ChildProcess.exited(process, err, who);
        }
    }

    String errorText() {
        return err.text();
    }

    private void closeInput() {
        try {
            input.close();
        } catch (IOException failure) {
            LOGGER.log(System.Logger.Level.DEBUG, "부하 자식 프로세스 입력 종료 실패", failure);
        }
    }

    static void stopAll(final List<Child> children) throws InterruptedException {
        children.forEach(Child::closeInput);
        for (final Child child : children) {
            ChildProcess.terminate(child.process);
        }
    }
}
