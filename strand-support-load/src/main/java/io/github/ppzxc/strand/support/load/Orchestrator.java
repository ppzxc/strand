package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class Orchestrator {
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String MEASUREMENT = "measurement";
    private static final String UNKNOWN_VALUE = "unknown";
    private static final String THROUGHPUT = "throughputPerSecond";
    private static final String LATENCY = "latencyMicros";

    private final RunConfig config;
    private final PrintStream out;
    private @Nullable LoadKeys keys;

    static final class RunFailed extends Exception {
        private static final long serialVersionUID = 1L;

        private transient @Nullable JsonObject kept;

        RunFailed(final String message) {
            super(message);
        }

        RunFailed(final String message, final Throwable cause) {
            super(message, cause);
        }

        void keep(final JsonObject measured) {
            kept = measured;
        }

        Optional<JsonObject> measured() {
            return Optional.ofNullable(kept);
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
        if (config.tls && keys == null) {
            keys = LoadKeys.create(config.certificateName);
        }
    }

    JsonObject executeSoak() throws RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        prepare();
        final JsonObject result = SoakReport.header(config);
        final LoadProcessRunner.Result completed;
        try {
            completed = new LoadProcessRunner(config, keys)
                    .runOnce(config.ratePerSecond(), RunConfig.LoadModelMode.CONFIGURED);
        } catch (RunFailed failure) {
            failure.measured().ifPresent(measured -> {
                measured.entrySet().forEach(entry -> result.add(entry.getKey(), entry.getValue()));
                failure.keep(result);
            });
            throw failure;
        }
        final JsonObject run = completed.output();
        final JsonObject measurement = run.getAsJsonObject(MEASUREMENT);

        final JsonObject series = new JsonObject();
        series.add(SERVER_ROLE, LoadRunReport.seriesJson(completed.serverSeries()));
        final List<JsonObject> loadgen = LoadGenMerge.samples(completed.raw());
        series.add(LOADGEN_ROLE, LoadRunReport.seriesJson(loadgen));

        final JsonObject trend = new JsonObject();
        trend.add(SERVER_ROLE, LoadRunReport.trendJson(completed.serverSeries()));
        trend.add(LOADGEN_ROLE, LoadRunReport.trendJson(loadgen));

        completed.serverErr().drain();
        final JsonObject leaks = SoakReport.leaks(config, completed.serverErr());

        final JsonObject load = new JsonObject();
        for (final String key : new String[] {
            "requests",
            "responses",
            "errors",
            UNKNOWN_VALUE,
            "observationFailures",
            ConnectionEnds.COUNT,
            ConnectionEnds.REASONS,
            THROUGHPUT
        }) {
            load.add(key, measurement.get(key));
        }
        load.add(LATENCY, measurement.get(LATENCY));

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

    private JsonObject runAll() throws RunFailed, InterruptedException, RunConfig.Invalid {
        final @Nullable Double saturation = saturation();
        final double rate = saturation == null ? config.ratePerSecond() : saturation * config.rateFraction();
        final List<JsonObject> runs = new ArrayList<>();
        for (int i = 0; i < config.repetitions; i++) {
            try {
                runs.add(new LoadProcessRunner(config, keys)
                        .runOnce(rate, RunConfig.LoadModelMode.CONFIGURED)
                        .output());
            } catch (RunFailed failure) {
                if (!runs.isEmpty() || (saturation != null && config.saturation <= 0)) {
                    failure.keep(LoadRunReport.buildResult(config, runs, saturation, rate));
                }
                throw failure;
            }
        }
        return LoadRunReport.buildResult(config, runs, saturation, rate);
    }

    private @Nullable Double saturation() throws RunFailed, InterruptedException, RunConfig.Invalid {
        final @Nullable Double saturation;
        if (!config.openLoop || config.rateFraction() <= 0) {
            saturation = null;
        } else if (config.saturation > 0) {
            saturation = config.saturation;
        } else {
            saturation = new LoadProcessRunner(config, keys)
                    .runOnce(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE)
                    .output()
                    .getAsJsonObject(MEASUREMENT)
                    .get(THROUGHPUT)
                    .getAsDouble();
        }
        return saturation;
    }

    JsonObject executeStall() throws RunFailed, IOException, InterruptedException {
        prepare();
        return new StallProbe(config, keys).run();
    }

    private void emit(final JsonObject result) throws IOException {
        LoadOutput.emit(result, config.output, out);
    }
}
