package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class Orchestrator {
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String MEASUREMENT = "measurement";
    private static final String UNKNOWN_VALUE = "unknown";
    private static final String THROUGHPUT = "throughputPerSecond";
    private static final String LATENCY = "latencyMicros";
    private static final String TLS = "tls";

    private final RunConfig config;
    private final PrintStream out;
    private @Nullable LoadKeys keys;

    static final class RunFailed extends Exception {
        private static final long serialVersionUID = 1L;

        RunFailed(final String message) {
            super(message);
        }

        RunFailed(final String message, final Throwable cause) {
            super(message, cause);
        }
    }

    Orchestrator(final RunConfig config, final PrintStream out) {
        this(config, out, null);
    }

    Orchestrator(final RunConfig config, final PrintStream out, final @Nullable LoadKeys keys) {
        this.config = config;
        this.out = out;
        this.keys = keys;
    }

    void run() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        emit(execute());
    }

    JsonObject execute() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        prepare();
        return runAll();
    }

    private void prepare() throws IOException, InterruptedException {
        if (config.jfr || config.asyncProfiler != null) {

            Files.createDirectories(Paths.get(config.profileDir));
        }
        if (config.tls && keys == null) {
            keys = LoadKeys.create(config.certificateName);
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
    JsonObject executeSoak() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        prepare();
        final LoadProcessRunner.Result completed =
                new LoadProcessRunner(config, keys).runOnce(config.ratePerSecond(), RunConfig.LoadModelMode.CONFIGURED);
        final JsonObject run = completed.output();
        final JsonObject measurement = run.getAsJsonObject(MEASUREMENT);

        final JsonObject series = new JsonObject();
        series.add(SERVER_ROLE, LoadRunReport.seriesJson(completed.serverSeries()));
        final List<JsonObject> loadgen = LoadGenMerge.samples(completed.raw());
        series.add(LOADGEN_ROLE, LoadRunReport.seriesJson(loadgen));

        final JsonObject trend = new JsonObject();
        trend.add(SERVER_ROLE, LoadRunReport.trendJson(completed.serverSeries()));
        trend.add(LOADGEN_ROLE, LoadRunReport.trendJson(loadgen));

        final JsonObject leaks = new JsonObject();
        completed.serverErr().drain();
        leaks.addProperty("count", completed.serverErr().leakCount());
        final JsonArray leakLines = new JsonArray();
        completed.serverErr().leakLines().forEach(leakLines::add);
        leaks.add("lines", leakLines);
        leaks.addProperty("detector", "netty ResourceLeakDetector(paranoid), 서버 표준 오류의 LEAK: 줄");

        leaks.addProperty("lowerBound", true);
        leaks.addProperty("applicable", Objects.equals(config.transport, "netty"));

        final JsonObject load = new JsonObject();
        for (final String key :
                new String[] {"requests", "responses", "errors", UNKNOWN_VALUE, "observationFailures", THROUGHPUT}) {
            load.add(key, measurement.get(key));
        }
        load.add(LATENCY, measurement.get(LATENCY));

        final JsonObject soakConfig = new JsonObject();
        soakConfig.addProperty("transport", config.transport);
        soakConfig.addProperty(TLS, config.tls);
        soakConfig.addProperty("connections", config.connections);
        config.addBodiesTo(soakConfig);
        soakConfig.addProperty("rateTargetPerSecond", config.ratePerSecond());
        soakConfig.addProperty("durationMillis", config.measure.toMillis());
        soakConfig.addProperty("sampleIntervalMillis", config.sampleInterval.toMillis());

        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "soak");
        result.addProperty("status", "OK");
        result.add("metadata", LoadRunReport.stallMetadata(config));
        result.add("config", soakConfig);
        result.add("load", load);
        result.add("series", series);
        result.add("trend", trend);
        result.add("leaks", leaks);
        for (final String name : new String[] {"processes", "machines", "sharedHost", "loadgens"}) {
            result.add(name, run.get(name));
        }
        final Judgement judgement = new Judgement();
        judgement.checkRun(measurement);
        judgement.requireZero(
                measurement.get("errors").getAsLong()
                        + measurement.get(UNKNOWN_VALUE).getAsLong(),
                "noFailure",
                "실패한 요청");
        judgement.requireZero(leaks.get("count").getAsLong(), "noLeak", "LEAK: 줄");
        judgement.addTo(result);
        return result;
    }

    Verdict runSoak() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final JsonObject result = executeSoak();
        emit(result);
        if (config.output != null) {
            out.print(VerdictReport.verdict(result));
        }
        return Verdict.valueOf(result.get(Judgement.OUTCOME).getAsString());
    }

    void runStall() throws RunFailed, IOException, InterruptedException {
        emit(executeStall());
    }

    private JsonObject runAll() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        double rate = config.ratePerSecond();
        @Nullable Double saturation = null;
        if (config.openLoop && config.rateFraction() > 0) {
            if (config.saturation > 0) {

                saturation = config.saturation;
            } else {

                final JsonObject saturationRun = new LoadProcessRunner(config, keys)
                        .runOnce(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE)
                        .output();
                saturation = saturationRun
                        .getAsJsonObject(MEASUREMENT)
                        .get(THROUGHPUT)
                        .getAsDouble();
            }
            rate = saturation * config.rateFraction();
        }
        final List<JsonObject> runs = new ArrayList<>();
        for (int i = 0; i < config.repetitions; i++) {
            runs.add(measuredRun(rate));
        }
        return LoadRunReport.buildResult(config, runs, saturation, rate);
    }

    private JsonObject measuredRun(final double rate)
            throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final JsonObject run = new LoadProcessRunner(config, keys)
                .runOnce(rate, RunConfig.LoadModelMode.CONFIGURED)
                .output();
        if (run.getAsJsonObject(MEASUREMENT).get("measureSeconds").getAsDouble() <= 0) {
            throw new RunFailed("부하 생성기가 측정 구간이 시작되기 전에 도착률 일정을 지키지 못해 포기했다. 도착률을 낮추거나 코어를 나눠 다시 잰다");
        }
        return run;
    }

    JsonObject executeStall() throws RunFailed, IOException, InterruptedException {
        prepare();
        return new StallProbe(config, keys).run();
    }

    private void emit(final JsonObject result) throws IOException {
        LoadOutput.emit(result, config.output, out);
    }
}
