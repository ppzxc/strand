package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.load.Orchestrator.RunFailed;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LoadProcessRunner {
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String ERROR_DETAILS = "): ";

    private final RunConfig config;
    private final String keystorePath;
    private final List<JsonObject> serverSeries = new ArrayList<>();

    @SuppressWarnings("ImmutableMemberCollection")
    @PolicyException(
            rule = "ImmutableMemberCollection",
            reason =
                    "This internal record uses a defensive JDK List.copyOf snapshot; adding Guava ImmutableList only for this carrier is not justified.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    record Result(JsonObject output, JsonObject raw, List<JsonObject> serverSeries, StderrCapture serverErr) {
        Result {
            serverSeries = List.copyOf(serverSeries);
        }
    }

    LoadProcessRunner(final RunConfig config, final String keystorePath) {
        this.config = config;
        this.keystorePath = keystorePath;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    Result runOnce(final double rate, final RunConfig.LoadModelMode loadModelMode)
            throws RunFailed, IOException, InterruptedException {
        serverSeries.clear();
        Process server = null;
        Process loadgen = null;
        try {
            final List<String> args = config.childArgs(rate, loadModelMode, keystorePath);
            server = ChildProcess.start(config, List.of(SERVER_ROLE), args);
            final StderrCapture serverErr = new StderrCapture(server.getErrorStream());
            final ChildProcess.Lines serverLines = new ChildProcess.Lines(server.getInputStream());
            final int port = ChildProcess.awaitReady(server, serverLines, serverErr);

            if (config.serverKillDelay != null) {
                ChildProcess.scheduleKill(server, config.serverKillDelay);
            }

            final List<String> loadgenArgs = new ArrayList<>(args);
            loadgenArgs.addAll(List.of("--port", String.valueOf(port)));
            loadgen = ChildProcess.start(config, List.of(LOADGEN_ROLE), loadgenArgs);
            final StderrCapture loadgenErr = new StderrCapture(loadgen.getErrorStream());
            final ChildProcess.Lines loadgenLines = new ChildProcess.Lines(loadgen.getInputStream());
            final LoadGenOutcome outcome =
                    awaitLoadGen(loadgen, loadgenLines, loadgenErr, server, serverLines, serverErr);
            final JsonObject raw = JsonParser.parseString(outcome.resultLine()).getAsJsonObject();
            final JsonObject output =
                    LoadRunReport.runJson(raw, outcome.serverResources(), server.pid(), loadgen.pid());
            return new Result(output, raw, serverSeries, serverErr);
        } finally {
            ChildProcess.terminate(loadgen);
            ChildProcess.terminate(server);
        }
    }

    private record LoadGenOutcome(String resultLine, JsonObject serverResources) {}

    private static final class LoadGenProgress {
        @Nullable
        JsonObject serverStart;

        @Nullable
        JsonObject serverEnd;

        @Nullable
        String resultLine;

        long nextSoakSample;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "RunConfig is an immutable value carrier; child-process supervision reads its scalar run-window settings.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private LoadGenOutcome awaitLoadGen(
            final Process loadgen,
            final ChildProcess.Lines loadgenLines,
            final StderrCapture loadgenErr,
            final Process server,
            final ChildProcess.Lines serverLines,
            final StderrCapture serverErr)
            throws RunFailed, InterruptedException {
        final long limit = System.nanoTime()
                + config.warmup.plus(config.measure).plus(Duration.ofMinutes(2)).toNanos();
        final LoadGenProgress progress = new LoadGenProgress();
        progress.nextSoakSample = System.nanoTime();
        while (System.nanoTime() < limit) {
            final String line = loadgenLines.poll(50);
            ensureServerRunning(server, serverErr);
            sampleSoakIfDue(server, serverLines, serverErr, progress);
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, ChildProcess.Lines.EOF)) {
                return finishLoadGen(loadgen, loadgenErr, progress);
            }
            recordLoadGenLine(line, server, serverLines, serverErr, progress);
        }
        throw new RunFailed("부하 생성기가 제한 시간 안에 끝나지 않았다");
    }

    private static void ensureServerRunning(final Process server, final StderrCapture serverErr) throws RunFailed {
        if (!server.isAlive()) {
            throw new RunFailed(
                    "서버 프로세스가 비정상 종료했다(종료 코드 " + ChildProcess.exitCode(server) + ERROR_DETAILS + serverErr.text());
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "RunConfig carries the configured soak sample interval as a scalar value.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void sampleSoakIfDue(
            final Process server,
            final ChildProcess.Lines serverLines,
            final StderrCapture serverErr,
            final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (config.soak
                && progress.serverStart != null
                && progress.serverEnd == null
                && System.nanoTime() >= progress.nextSoakSample) {
            serverSeries.add(
                    ChildProcess.sampleServer(server, serverLines, serverErr).resources());
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "RunConfig and LoadGenProgress carry scalar settings and per-run sampling state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void recordLoadGenLine(
            final String line,
            final Process server,
            final ChildProcess.Lines serverLines,
            final StderrCapture serverErr,
            final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (Objects.equals(line, "PHASE MEASURE_START")) {
            progress.serverStart =
                    ChildProcess.sampleServer(server, serverLines, serverErr).resources();
            serverSeries.add(progress.serverStart);
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
        } else if (Objects.equals(line, "PHASE MEASURE_END")) {
            progress.serverEnd =
                    ChildProcess.sampleServer(server, serverLines, serverErr).resources();
            serverSeries.add(progress.serverEnd);
        } else if (line.startsWith("{")) {
            progress.resultLine = line;
        }
    }

    private static LoadGenOutcome finishLoadGen(
            final Process loadgen, final StderrCapture loadgenErr, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        loadgen.waitFor(Duration.ofSeconds(10));
        if (loadgen.isAlive() || loadgen.exitValue() != 0) {
            throw new RunFailed("부하 생성기 프로세스가 비정상 종료했다(종료 코드 " + ChildProcess.exitCode(loadgen) + ERROR_DETAILS
                    + loadgenErr.text());
        }
        if (progress.resultLine == null || progress.serverStart == null || progress.serverEnd == null) {
            throw new RunFailed("부하 생성기가 결과를 내지 않았다: " + loadgenErr.text());
        }
        return new LoadGenOutcome(progress.resultLine, ResourceSampler.delta(progress.serverStart, progress.serverEnd));
    }
}
