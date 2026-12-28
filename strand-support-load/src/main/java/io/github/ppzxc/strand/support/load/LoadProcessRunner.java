package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.support.load.Orchestrator.RunFailed;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class LoadProcessRunner {
    private final RunConfig config;
    private final @Nullable LoadKeys keys;
    private final List<JsonObject> serverSeries = new ArrayList<>();

    @SuppressWarnings("ImmutableMemberCollection")
    record Result(JsonObject output, JsonObject raw, List<JsonObject> serverSeries, StderrCapture serverErr) {
        Result {
            serverSeries = List.copyOf(serverSeries);
        }
    }

    LoadProcessRunner(final RunConfig config, final @Nullable LoadKeys keys) {
        this.config = config;
        this.keys = config.tls ? keys : null;
    }

    Result runOnce(final double rate, final RunConfig.LoadModelMode loadModelMode)
            throws RunFailed, IOException, InterruptedException {
        serverSeries.clear();
        final List<Child> children = new ArrayList<>();
        try {
            final List<String> args = config.childArgs(rate, loadModelMode);
            final Child server = Child.start(config, ChildProcess.SERVER_ROLE, 0, args);
            children.add(server);
            final Child.Ready ready = server.awaitReady(keys == null ? null : keys.keyStore);
            if (config.serverKillDelay != null) {
                ChildProcess.scheduleKill(server.process, config.serverKillDelay);
            }
            final List<String> loadgenArgs = new ArrayList<>(args);
            loadgenArgs.addAll(List.of("--port", String.valueOf(ready.port())));
            final Child loadgen = Child.start(config, ChildProcess.LOADGEN_ROLE, 0, loadgenArgs);
            children.add(loadgen);
            final List<JsonObject> machines = startTogether(List.of(loadgen), server);
            final LoadGenOutcome outcome = awaitLoadGen(loadgen, server);
            final JsonObject raw = LoadGenMerge.merge(
                    List.of(JsonParser.parseString(outcome.resultLine()).getAsJsonObject()));
            final JsonObject output = LoadRunReport.runJson(
                    raw, outcome.serverResources(), Machine.pidIn(ready.machine()), Machine.pidIn(machines.get(0)));
            Machine.addTo(output, ready.machine(), machines);
            return new Result(output, raw, serverSeries, server.err);
        } finally {
            Child.stopAll(children);
        }
    }

    private List<JsonObject> startTogether(final List<Child> loadgens, final Child server)
            throws RunFailed, IOException, InterruptedException {
        final List<JsonObject> machines = new ArrayList<>();
        for (final Child loadgen : loadgens) {
            try {
                machines.add(loadgen.awaitReady(keys == null ? null : keys.certificate)
                        .machine());
            } catch (RunFailed failure) {
                server.requireRunning();
                throw failure;
            }
        }
        for (final Child loadgen : loadgens) {
            loadgen.send(LoadControl.START);
        }
        return machines;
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

    @SuppressWarnings({"PMD.LawOfDemeter"})
    private LoadGenOutcome awaitLoadGen(final Child loadgen, final Child server)
            throws RunFailed, InterruptedException {
        final long limit = System.nanoTime()
                + config.warmup
                        .plus(config.measured)
                        .plus(Duration.ofMinutes(2))
                        .toNanos();
        final LoadGenProgress progress = new LoadGenProgress();
        progress.nextSoakSample = System.nanoTime();
        while (System.nanoTime() < limit) {
            final String line = loadgen.poll(50);
            server.requireRunning();
            sampleSoakIfDue(server, progress);
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, ChildProcess.Lines.EOF)) {
                return finishLoadGen(loadgen, progress);
            }
            recordLoadGenLine(line, server, progress);
        }
        throw new RunFailed("부하 생성기가 제한 시간 안에 끝나지 않았다");
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private void sampleSoakIfDue(final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (config.soak
                && progress.serverStart != null
                && progress.serverEnd == null
                && System.nanoTime() >= progress.nextSoakSample) {
            serverSeries.add(server.sample().resources());
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private void recordLoadGenLine(final String line, final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (line.startsWith(LoadMarks.PHASE) && progress.serverStart == null) {
            progress.serverStart = server.sample().resources();
            serverSeries.add(progress.serverStart);
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
        } else if (Objects.equals(line, LoadMarks.FINISHED)) {
            progress.serverEnd = server.sample().resources();
            serverSeries.add(progress.serverEnd);
        } else if (line.startsWith("{")) {
            progress.resultLine = line;
        }
    }

    private static LoadGenOutcome finishLoadGen(final Child loadgen, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        loadgen.requireNormalExit();
        if (progress.resultLine == null || progress.serverStart == null || progress.serverEnd == null) {
            throw new RunFailed("부하 생성기가 결과를 내지 않았다: " + loadgen.errorText());
        }
        return new LoadGenOutcome(progress.resultLine, ResourceSampler.delta(progress.serverStart, progress.serverEnd));
    }
}
