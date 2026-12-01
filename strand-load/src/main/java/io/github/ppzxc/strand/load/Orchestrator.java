package io.github.ppzxc.strand.load;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Orchestrator {
    private static final System.Logger LOGGER = System.getLogger(Orchestrator.class.getName());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String MEASUREMENT = "measurement";
    private static final String UNKNOWN_VALUE = "unknown";
    private static final String THROUGHPUT = "throughputPerSecond";
    private static final String LATENCY = "latencyMicros";
    private static final String TLS = "tls";

    private final RunConfig config;
    private final PrintStream out;
    private final @Nullable String presetKeystore;
    private @Nullable Path keystoreDir;
    private String keystorePath = "";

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

    Orchestrator(final RunConfig config, final PrintStream out, final @Nullable String presetKeystore) {
        this.config = config;
        this.out = out;
        this.presetKeystore = presetKeystore;
    }

    void run() throws RunFailed, IOException, InterruptedException {
        emit(execute());
    }

    JsonObject execute() throws RunFailed, IOException, InterruptedException {
        try {
            prepareKeystore();
            return runAll();
        } finally {
            cleanupKeystore();
        }
    }

    private void prepareKeystore() throws IOException, InterruptedException {
        if (config.jfr || config.asyncProfiler != null) {

            Files.createDirectories(Paths.get(config.profileDir));
        }
        if (!config.tls) {
            return;
        }
        if (presetKeystore != null) {
            keystorePath = presetKeystore;
        } else {
            keystoreDir = Files.createTempDirectory("strand-load-tls");
            keystorePath = LoadTls.createKeystore(keystoreDir).toString();
        }
    }

    private void cleanupKeystore() {
        if (keystoreDir != null) {
            try {
                LoadTls.deleteTree(keystoreDir);
            } catch (IOException failure) {
                LOGGER.log(System.Logger.Level.WARNING, "임시 TLS 키 저장소 삭제 실패: " + keystoreDir, failure);
            }
        }
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The soak result is assembled only after the measured child run completes; keeping each value beside its source preserves measurement and leak-snapshot order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "RunConfig is an immutable value carrier; this method copies its scalar measurement settings into result metadata.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    JsonObject executeSoak() throws RunFailed, IOException, InterruptedException {
        try {
            prepareKeystore();
            final LoadProcessRunner.Result completed = new LoadProcessRunner(config, keystorePath)
                    .runOnce(config.ratePerSecond(), RunConfig.LoadModelMode.CONFIGURED);
            final JsonObject run = completed.output();
            final JsonObject measurement = run.getAsJsonObject(MEASUREMENT);

            final JsonObject series = new JsonObject();
            series.add(SERVER_ROLE, LoadRunReport.seriesJson(completed.serverSeries()));
            final JsonArray loadgenSamples =
                    completed.raw().has("samples") ? completed.raw().getAsJsonArray("samples") : new JsonArray();
            final List<JsonObject> loadgen = new ArrayList<>();
            loadgenSamples.forEach(e -> loadgen.add(e.getAsJsonObject()));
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
                    new String[] {"requests", "responses", "errors", UNKNOWN_VALUE, "observationFailures", THROUGHPUT
                    }) {
                load.add(key, measurement.get(key));
            }
            load.add(LATENCY, measurement.get(LATENCY));

            final JsonObject soakConfig = new JsonObject();
            soakConfig.addProperty("transport", config.transport);
            soakConfig.addProperty(TLS, config.tls);
            soakConfig.addProperty("connections", config.connections);
            soakConfig.addProperty("bodyBytes", config.bodyBytes);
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
            return result;
        } finally {
            cleanupKeystore();
        }
    }

    void runSoak() throws RunFailed, IOException, InterruptedException {
        emit(executeSoak());
    }

    void runStall() throws RunFailed, IOException, InterruptedException {
        emit(executeStall());
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject runAll() throws RunFailed, IOException, InterruptedException {
        double rate = config.ratePerSecond();
        @Nullable Double saturation = null;
        if (config.openLoop && config.rateFraction() > 0) {
            if (config.saturation > 0) {

                saturation = config.saturation;
            } else {

                final JsonObject saturationRun = new LoadProcessRunner(config, keystorePath)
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
            runs.add(new LoadProcessRunner(config, keystorePath)
                    .runOnce(rate, RunConfig.LoadModelMode.CONFIGURED)
                    .output());
        }
        return LoadRunReport.buildResult(config, runs, saturation, rate);
    }

    JsonObject executeStall() throws RunFailed, IOException, InterruptedException {
        try {
            prepareKeystore();
            return new StallProbe(config, keystorePath).run();
        } finally {
            cleanupKeystore();
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Output paths are derived only when a file output was configured.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void emit(final JsonObject result) throws IOException {
        final String json = GSON.toJson(result);
        if (this.config.output == null) {
            out.println(json);
        } else {
            final Path path = Paths.get(this.config.output);
            final Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, json + System.lineSeparator());
        }
    }
}
