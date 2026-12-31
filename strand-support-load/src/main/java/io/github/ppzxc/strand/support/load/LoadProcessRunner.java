package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import io.github.ppzxc.strand.support.load.Orchestrator.RunFailed;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

final class LoadProcessRunner {
    private static final System.Logger LOGGER = System.getLogger(LoadProcessRunner.class.getName());
    private static final Duration REPORT_LIMIT = Duration.ofSeconds(LoadSupport.WAIT_SECONDS + 5);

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
            throws RunFailed, InterruptedException, RunConfig.Invalid {
        serverSeries.clear();
        final List<Child> children = new ArrayList<>();
        final LoadGenProgress progress = new LoadGenProgress();
        try {
            return measure(rate, loadModelMode, children, progress);
        } catch (IOException e) {
            final RunFailed failure = new RunFailed("자식 프로세스를 시작하거나 명령을 보내지 못했다: " + e, e);
            keepMeasured(failure, children, progress);
            throw failure;
        } catch (RunFailed failure) {
            keepMeasured(failure, children, progress);
            throw failure;
        } finally {
            Child.stopAll(children);
        }
    }

    private Result measure(
            final double rate,
            final RunConfig.LoadModelMode loadModelMode,
            final List<Child> children,
            final LoadGenProgress progress)
            throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final Child server = Child.start(config, ChildProcess.SERVER_ROLE, 0, config.childArgs(rate, loadModelMode));
        children.add(server);
        final Child.Ready ready = server.awaitReady(keys == null ? null : keys.keyStore);
        if (config.serverKillDelay != null) {
            ChildProcess.scheduleKill(server.process, config.serverKillDelay);
        }
        final List<Child> loadgens = new ArrayList<>();
        for (int i = 0; i < config.loadgens; i++) {
            final Child loadgen = Child.start(
                    config, ChildProcess.LOADGEN_ROLE, i, config.loadgenArgs(i, rate, loadModelMode, ready.port()));
            children.add(loadgen);
            loadgens.add(loadgen);
        }
        final List<JsonObject> machines = startTogether(loadgens, server);
        awaitLoadGen(loadgens, server, progress);
        final List<JsonObject> reports = progress.reportsOf(loadgens);
        final JsonObject raw = LoadGenMerge.merge(reports);
        raw.addProperty("loadgenCpuSaturated", Machine.cpuSaturated(machines, reports));
        final JsonObject output = LoadRunReport.runJson(
                raw, progress.serverResources(), Machine.pidIn(ready.machine()), Machine.pidIn(machines.get(0)));
        Machine.addTo(output, ready.machine(), machines);
        output.add("loadgens", LoadGenMerge.separately(reports, machines));
        return new Result(output, raw, serverSeries, server.err);
    }

    private void keepMeasured(final RunFailed failure, final List<Child> children, final LoadGenProgress progress)
            throws InterruptedException {
        if (!config.sampled || serverSeries.isEmpty()) {
            return;
        }
        final JsonObject series = new JsonObject();
        series.add(ChildProcess.SERVER_ROLE, LoadRunReport.seriesJson(serverSeries));
        final JsonObject measured = new JsonObject();
        measured.add("series", series);
        if (config.soak) {
            measured.add("leaks", SoakReport.leaks(config, children.get(0).err));
        }
        if (progress.finished > 0) {
            progress.awaitReports(children.subList(1, children.size()));
        }
        progress.addReportsTo(measured);
        failure.keep(measured);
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

    private static final class LoadGenProgress {
        final Map<Child, JsonObject> reports = new ConcurrentHashMap<>();
        final Set<Child> ended = ConcurrentHashMap.newKeySet();
        final Set<String> phases = ConcurrentHashMap.newKeySet();
        String phase = "";

        @Nullable
        JsonObject serverStart;

        @Nullable
        JsonObject serverEnd;

        int finished;
        long nextSoakSample;

        List<JsonObject> reportsOf(final List<Child> loadgens) {
            return loadgens.stream()
                    .map(loadgen -> Objects.requireNonNull(reports.get(loadgen)))
                    .toList();
        }

        void tag(final JsonObject sample) {
            sample.addProperty(ResourceSampler.PHASE, phase);
        }

        void recordReport(final @Nullable String line, final Child loadgen) {
            if (Objects.equals(line, ChildProcess.Lines.EOF)) {
                ended.add(loadgen);
            } else if (line != null && line.startsWith("{")) {
                try {
                    reports.put(loadgen, JsonParser.parseString(line).getAsJsonObject());
                } catch (JsonSyntaxException cutOff) {
                    LOGGER.log(System.Logger.Level.DEBUG, "부하 생성기의 보고가 중간에 끊겼다", cutOff);
                }
            }
        }

        void awaitReports(final List<Child> loadgens) throws InterruptedException {
            final long limit = System.nanoTime() + REPORT_LIMIT.toNanos();
            final List<Child> waiting = new ArrayList<>(loadgens);
            waiting.removeAll(ended);
            while (!waiting.isEmpty() && System.nanoTime() < limit) {
                for (final Child loadgen : waiting) {
                    recordReport(loadgen.poll(50), loadgen);
                }
                waiting.removeAll(reports.keySet());
                waiting.removeAll(ended);
            }
        }

        void addReportsTo(final JsonObject measured) {
            if (!reports.isEmpty()) {
                measured.add("reported", LoadGenMerge.merge(List.copyOf(reports.values())));
                measured.addProperty("reportedLoadgens", reports.size());
            }
        }

        void requireReport(final Child loadgen) throws RunFailed, InterruptedException {
            loadgen.requireNormalExit();
            if (!reports.containsKey(loadgen)) {
                throw new RunFailed("부하 생성기가 결과를 내지 않았다: " + loadgen.errorText());
            }
        }

        JsonObject serverResources() {
            return ResourceSampler.delta(Objects.requireNonNull(serverStart), Objects.requireNonNull(serverEnd));
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
    private void awaitLoadGen(final List<Child> loadgens, final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        final long limit = System.nanoTime()
                + config.warmup
                        .plus(config.measured)
                        .plus(Duration.ofMinutes(2))
                        .toNanos();
        final long pollMillis = Math.max(1, 50 / loadgens.size());
        final List<Child> running = new ArrayList<>(loadgens);
        while (!running.isEmpty()) {
            for (final Child loadgen : loadgens) {
                final String line = running.contains(loadgen) ? loadgen.poll(pollMillis) : null;
                progress.recordReport(line, loadgen);
                server.requireRunning();
                sampleSoakIfDue(server, progress);
                if (Objects.equals(line, ChildProcess.Lines.EOF)) {
                    progress.requireReport(loadgen);
                    running.remove(loadgen);
                } else if (line != null) {
                    recordLoadGenLine(line, server, progress);
                }
            }
            if (System.nanoTime() >= limit) {
                throw new RunFailed("부하 생성기가 제한 시간 안에 끝나지 않았다");
            }
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private void sampleSoakIfDue(final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (config.sampled
                && progress.serverStart != null
                && progress.serverEnd == null
                && System.nanoTime() >= progress.nextSoakSample) {
            sampleServer(server, progress);
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
        }
    }

    private JsonObject sampleServer(final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        final JsonObject sample = server.sample().resources();
        progress.tag(sample);
        serverSeries.add(sample);
        return sample;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private void recordLoadGenLine(final String line, final Child server, final LoadGenProgress progress)
            throws RunFailed, InterruptedException {
        if (line.startsWith(LoadMarks.PHASE) && progress.phases.add(line)) {
            progress.phase = line.substring(LoadMarks.PHASE.length());
            final JsonObject sample = sampleServer(server, progress);
            progress.nextSoakSample = System.nanoTime() + config.sampleInterval.toNanos();
            if (progress.serverStart == null) {
                progress.serverStart = sample;
            }
        } else if (Objects.equals(line, LoadMarks.FINISHED)) {
            progress.finished++;
            if (progress.finished == config.loadgens) {
                progress.serverEnd = sampleServer(server, progress);
            }
        }
    }
}
