package io.github.ppzxc.strand.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.ToDoubleFunction;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LoadRunReport {
    private static final System.Logger LOGGER = System.getLogger(LoadRunReport.class.getName());
    private static final int MIN_TREND_SAMPLES = 2;
    private static final String MEASUREMENT = "measurement";
    private static final String UNKNOWN_VALUE = "unknown";
    private static final String THROUGHPUT = "throughputPerSecond";
    private static final String LATENCY = "latencyMicros";
    private static final String TLS = "tls";

    private LoadRunReport() {}

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.AvoidInstantiatingObjectsInLoops"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Report rows are initialized beside each source sample.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each sample row needs its own mutable JsonObject before it is appended to the result array.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonArray seriesJson(final List<JsonObject> samples) {
        final JsonArray array = new JsonArray();
        if (!samples.isEmpty()) {
            final long startNanos =
                    samples.get(0).get(ResourceSampler.NANO_TIME).getAsLong();
            for (final JsonObject sample : samples) {
                final JsonObject point = new JsonObject();
                point.addProperty(
                        "tSeconds", (sample.get(ResourceSampler.NANO_TIME).getAsLong() - startNanos) / 1e9);
                point.addProperty(
                        ResourceSampler.RSS_BYTES,
                        sample.get(ResourceSampler.RSS_BYTES).getAsLong());
                point.addProperty(
                        ResourceSampler.THREADS,
                        sample.get(ResourceSampler.THREADS).getAsInt());
                point.addProperty("heapUsedBytes", sample.get("heapUsedBytes").getAsLong());
                point.addProperty(
                        ResourceSampler.GC_COUNT,
                        sample.get(ResourceSampler.GC_COUNT).getAsLong());
                point.addProperty(
                        ResourceSampler.GC_TIME_MILLIS,
                        sample.get(ResourceSampler.GC_TIME_MILLIS).getAsLong());
                point.addProperty("cpuSeconds", sample.get("cpuNanos").getAsLong() / 1e9);
                array.add(point);
            }
        }
        return array;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Trend values are derived from the first and last source samples.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject trendJson(final List<JsonObject> samples) {
        final JsonObject trend = new JsonObject();
        if (samples.size() >= MIN_TREND_SAMPLES) {
            final JsonObject first = samples.get(0);
            final JsonObject last = samples.get(samples.size() - 1);
            final double hours = (last.get(ResourceSampler.NANO_TIME).getAsLong()
                            - first.get(ResourceSampler.NANO_TIME).getAsLong())
                    / 3.6e12;
            final long rssGrowth = last.get(ResourceSampler.RSS_BYTES).getAsLong()
                    - first.get(ResourceSampler.RSS_BYTES).getAsLong();
            trend.addProperty("rssGrowthBytes", rssGrowth);
            trend.addProperty("rssGrowthBytesPerHour", hours > 0 ? rssGrowth / hours : 0);
            trend.addProperty(
                    "threadGrowth",
                    last.get(ResourceSampler.THREADS).getAsInt()
                            - first.get(ResourceSampler.THREADS).getAsInt());
            trend.addProperty(
                    ResourceSampler.GC_COUNT,
                    last.get(ResourceSampler.GC_COUNT).getAsLong()
                            - first.get(ResourceSampler.GC_COUNT).getAsLong());
        }
        return trend;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Run metrics are converted from the completed child result.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject runJson(
            final JsonObject raw, final JsonObject serverResources, final long serverPid, final long loadgenPid)
            throws Orchestrator.RunFailed {
        final long measureNanos = raw.get("measureNanos").getAsLong();
        if (measureNanos <= 0) {
            throw new Orchestrator.RunFailed("부하 생성기가 측정 구간이 시작되기 전에 도착률 일정을 지키지 못해 포기했다. 도착률을 낮추거나 코어를 나눠 다시 잰다");
        }
        final double seconds = measureNanos / 1e9;
        final long responses = raw.get("responses").getAsLong();
        final long windowResponses = raw.get("windowResponses").getAsLong();
        final JsonObject measurement = new JsonObject();
        measurement.addProperty("requests", raw.get("requests").getAsLong());
        measurement.addProperty("responses", responses);
        measurement.addProperty("errors", raw.get("errors").getAsLong());
        measurement.addProperty(UNKNOWN_VALUE, raw.get(UNKNOWN_VALUE).getAsLong());
        measurement.addProperty("measureSeconds", seconds);
        measurement.addProperty(THROUGHPUT, windowResponses / seconds);
        measurement.add(LATENCY, raw.get(LATENCY));
        measurement.add("latencyBasis", raw.get("latencyBasis"));
        measurement.add("sendLagP99Micros", raw.get("sendLagP99Micros"));
        measurement.add("loadgenBottleneck", raw.get("loadgenBottleneck"));
        if (raw.has(TLS)) {
            measurement.add("negotiatedTls", raw.get(TLS));
        }
        final JsonObject resources = new JsonObject();
        resources.add("server", serverResources);
        resources.add("loadgen", raw.get("resources"));
        measurement.add("resources", resources);
        final JsonObject processes = new JsonObject();
        processes.addProperty("server", serverPid);
        processes.addProperty("loadgen", loadgenPid);
        final JsonObject run = new JsonObject();
        run.add(MEASUREMENT, measurement);
        run.add("processes", processes);
        return run;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Result metadata and summary are assembled from completed runs.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "RunConfig is immutable input to this result serializer.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject buildResult(
            final RunConfig config, final List<JsonObject> runs, final @Nullable Double saturation, final double rate) {
        final JsonObject configJson = new JsonObject();
        configJson.addProperty("transport", config.transport);
        configJson.addProperty("loadgenTransport", config.loadgenTransport);
        configJson.addProperty("binding", config.binding);
        if (Objects.equals(config.transport, "netty")) {
            configJson.addProperty("nettyEventLoops", ServerRole.NETTY_EVENT_LOOPS);
        }
        configJson.addProperty(TLS, config.tls);
        if (config.tls) {
            final JsonObject policy = new JsonObject();
            policy.addProperty("protocol", LoadTls.PROTOCOL);
            policy.addProperty("cipherSuite", LoadTls.CIPHER_SUITE);
            policy.addProperty("provider", "JDK default");
            configJson.add("tlsPolicy", policy);
        } else {
            configJson.addProperty("plaintextControl", true);
        }
        configJson.addProperty("connections", config.connections);
        configJson.addProperty("bodyBytes", config.bodyBytes);
        configJson.addProperty("inflight", config.effectiveInflight());
        configJson.addProperty("loadModel", config.openLoop ? "open-loop" : "closed-loop");
        if (config.openLoop) {
            configJson.addProperty("rateTargetPerSecond", rate);
            if (saturation != null) {
                configJson.addProperty("saturationThroughputPerSecond", saturation);
                configJson.addProperty("rateFractionOfSaturation", config.rateFraction());
            }
        }
        configJson.addProperty("warmupMillis", config.warmup.toMillis());
        configJson.addProperty("measureMillis", config.measure.toMillis());
        configJson.addProperty("repetitions", config.repetitions);
        if (!config.serverDelay.isZero()) {
            configJson.addProperty("serverDelayMillis", config.serverDelay.toMillis());
        }

        final JsonObject metadata = environmentMetadata();
        metadata.add("config", configJson);
        final JsonArray runArray = new JsonArray();
        runs.forEach(runArray::add);
        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("status", "OK");
        result.add("metadata", metadata);
        result.add("runs", runArray);
        result.add("summary", summary(runs));
        return result;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Summary values are built from completed measurements.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject summary(final List<JsonObject> runs) {
        final JsonObject summary = new JsonObject();
        summary.add(THROUGHPUT, stats(runs, m -> m.get(THROUGHPUT).getAsDouble()));
        final JsonObject latency = new JsonObject();
        for (final String percentile : new String[] {"p50", "p99", "p999", "max"}) {
            latency.add(
                    percentile,
                    stats(runs, m -> m.getAsJsonObject(LATENCY).get(percentile).getAsDouble()));
        }
        summary.add(LATENCY, latency);
        return summary;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Statistics values are initialized beside the completed run stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject stats(final List<JsonObject> runs, final ToDoubleFunction<JsonObject> value) {
        final double[] values = runs.stream()
                .mapToDouble(run -> value.applyAsDouble(run.getAsJsonObject(MEASUREMENT)))
                .sorted()
                .toArray();
        final int sampleCount = values.length;
        final double median = sampleCount % 2 == 1
                ? values[sampleCount / 2]
                : (values[sampleCount / 2 - 1] + values[sampleCount / 2]) / 2.0;
        final JsonObject stats = new JsonObject();
        stats.addProperty("median", median);
        stats.addProperty("min", values[0]);
        stats.addProperty("max", values[sampleCount - 1]);
        return stats;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Environment metadata is initialized as each value is read.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject environmentMetadata() {
        final JsonObject metadata = new JsonObject();
        metadata.addProperty("jdk", System.getProperty("java.vm.name") + " " + System.getProperty("java.version"));
        metadata.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        metadata.addProperty("cores", Runtime.getRuntime().availableProcessors());
        metadata.addProperty("gitSha", gitSha());
        return metadata;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Stall metadata is assembled from the validated run configuration.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject stallMetadata(final RunConfig runConfig) {
        final JsonObject config = new JsonObject();
        config.addProperty("transport", runConfig.transport);
        config.addProperty(TLS, runConfig.tls);
        if (!runConfig.tls) {
            config.addProperty("plaintextControl", true);
        }
        final JsonObject metadata = environmentMetadata();
        metadata.add("config", config);
        return metadata;
    }

    private static final class GitSha {
        private static final String VALUE = readGitSha();
    }

    static String gitSha() {
        return GitSha.VALUE;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.LawOfDemeter", "PMD.DoNotUseThreads"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The git process output is read only after the process starts.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Process exposes command output through getInputStream; this method reads the git revision text.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.DoNotUseThreads",
            reason = "Preserve the caller's interrupt status when git revision lookup is interrupted.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String readGitSha() {
        String sha = "unknown";
        try {
            final Process process = new ProcessBuilder("git", "rev-parse", "HEAD")
                    .redirectErrorStream(true)
                    .start();
            if (process.waitFor(Duration.ofSeconds(5))) {
                final String revision =
                        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                if (process.exitValue() == 0 && !revision.isEmpty()) {
                    sha = revision;
                }
            } else {
                process.destroyForcibly();
            }
        } catch (IOException e) {
            LOGGER.log(System.Logger.Level.DEBUG, "Git 커밋 SHA 읽기 실패", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return sha;
    }
}
