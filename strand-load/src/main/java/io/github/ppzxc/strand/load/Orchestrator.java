package io.github.ppzxc.strand.load;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Orchestrator {
    private static final String MEASUREMENT_KEY = "measurement";
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String UNKNOWN = "unknown";
    private static final String THROUGHPUT_RATE = "throughputPerSecond";
    private static final String LATENCY_MICROS = "latencyMicros";
    private static final String TLS_KEY = "tls";
    private static final String NANO_TIME = "nanoTime";
    private static final String RSS_BYTES = "rssBytes";
    private static final String THREADS = "threads";
    private static final String GC_COUNT = "gcCount";
    private static final String EXIT_DELIMITER = "): ";

    private static final System.Logger LOGGER = System.getLogger(Orchestrator.class.getName());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final long UNRESPONSIVE = 6;
    private static final int MIN_TREND_SAMPLES = 2;
    private static final int MAX_MARKER_SIZE = 5;
    private static final int LINE_FEED = '\n';

    private static final Duration STARTUP_LIMIT = Duration.ofSeconds(60);

    private final RunConfig config;
    private final PrintStream out;
    private final @Nullable String presetKeystore;
    private @Nullable Path keystoreDir;
    private String keystorePath = "";
    private final List<JsonObject> serverSeries = new ArrayList<>();
    private @Nullable StderrCapture lastServerErr;
    private @Nullable JsonObject lastRaw;

    @SuppressWarnings("PMD.SingularField")
    @PolicyException(
            rule = "PMD.SingularField",
            reason = "sampleServer records close notices for stallOnce, which checks them after each sample call.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private @Nullable String lastClosed;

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

    JsonObject executeSoak() throws RunFailed, IOException, InterruptedException {
        try {
            prepareKeystore();
            final JsonObject run = runOnce(config.rate, RunConfig.LoadModelMode.CONFIGURED);
            final JsonObject measurement = run.getAsJsonObject(MEASUREMENT_KEY);

            final JsonObject series = new JsonObject();
            series.add(SERVER_ROLE, seriesJson(serverSeries));
            final JsonArray loadgenSamples =
                    lastRaw.has("samples") ? lastRaw.getAsJsonArray("samples") : new JsonArray();
            final List<JsonObject> loadgen = new ArrayList<>();
            loadgenSamples.forEach(e -> loadgen.add(e.getAsJsonObject()));
            series.add(LOADGEN_ROLE, seriesJson(loadgen));

            final JsonObject trend = new JsonObject();
            trend.add(SERVER_ROLE, trendJson(serverSeries));
            trend.add(LOADGEN_ROLE, trendJson(loadgen));

            final JsonObject leaks = new JsonObject();
            lastServerErr.drain();
            leaks.addProperty("count", lastServerErr.leakCount());
            final JsonArray leakLines = new JsonArray();
            lastServerErr.leakLines().forEach(leakLines::add);
            leaks.add("lines", leakLines);
            leaks.addProperty("detector", "netty ResourceLeakDetector(paranoid), 서버 표준 오류의 LEAK: 줄");

            leaks.addProperty("lowerBound", true);
            leaks.addProperty("applicable", Objects.equals(config.transport, "netty"));

            final JsonObject load = new JsonObject();
            for (final String key :
                    new String[] {"requests", "responses", "errors", UNKNOWN, "observationFailures", THROUGHPUT_RATE}) {
                load.add(key, measurement.get(key));
            }
            load.add(LATENCY_MICROS, measurement.get(LATENCY_MICROS));

            final JsonObject soakConfig = new JsonObject();
            soakConfig.addProperty("transport", config.transport);
            soakConfig.addProperty(TLS_KEY, config.tls);
            soakConfig.addProperty("connections", config.connections);
            soakConfig.addProperty("bodyBytes", config.bodyBytes);
            soakConfig.addProperty("rateTargetPerSecond", config.rate);
            soakConfig.addProperty("durationMillis", config.measureMillis());
            soakConfig.addProperty("sampleIntervalMillis", config.sampleIntervalMillis());

            final JsonObject result = new JsonObject();
            result.addProperty("schemaVersion", 1);
            result.addProperty("kind", "soak");
            result.addProperty("status", "OK");
            result.add("metadata", stallMetadata());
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

    private static JsonArray seriesJson(final List<JsonObject> samples) {
        final JsonArray array = new JsonArray();
        if (!samples.isEmpty()) {
            final long startNanos = samples.get(0).get(NANO_TIME).getAsLong();
            for (final JsonObject sample : samples) {
                final JsonObject point = new JsonObject();
                point.addProperty("tSeconds", (sample.get(NANO_TIME).getAsLong() - startNanos) / 1e9);
                point.addProperty(RSS_BYTES, sample.get(RSS_BYTES).getAsLong());
                point.addProperty(THREADS, sample.get(THREADS).getAsInt());
                point.addProperty("heapUsedBytes", sample.get("heapUsedBytes").getAsLong());
                point.addProperty(GC_COUNT, sample.get(GC_COUNT).getAsLong());
                point.addProperty("gcTimeMillis", sample.get("gcTimeMillis").getAsLong());
                point.addProperty("cpuSeconds", sample.get("cpuNanos").getAsLong() / 1e9);
                array.add(point);
            }
        }
        return array;
    }

    private static JsonObject trendJson(final List<JsonObject> samples) {
        final JsonObject trend = new JsonObject();
        if (samples.size() >= MIN_TREND_SAMPLES) {
            final JsonObject first = samples.get(0);
            final JsonObject last = samples.get(samples.size() - 1);
            final double hours =
                    (last.get(NANO_TIME).getAsLong() - first.get(NANO_TIME).getAsLong()) / 3.6e12;
            final long rssGrowth =
                    last.get(RSS_BYTES).getAsLong() - first.get(RSS_BYTES).getAsLong();
            trend.addProperty("rssGrowthBytes", rssGrowth);
            trend.addProperty("rssGrowthBytesPerHour", hours > 0 ? rssGrowth / hours : 0);
            trend.addProperty(
                    "threadGrowth",
                    last.get(THREADS).getAsInt() - first.get(THREADS).getAsInt());
            trend.addProperty(
                    GC_COUNT,
                    last.get(GC_COUNT).getAsLong() - first.get(GC_COUNT).getAsLong());
        }
        return trend;
    }

    void runStall() throws RunFailed, IOException, InterruptedException {
        emit(executeStall());
    }

    private JsonObject runAll() throws RunFailed, IOException, InterruptedException {
        double rate = config.rate;
        @Nullable Double saturation = null;
        if (config.openLoop && config.rateFraction > 0) {
            if (config.saturation > 0) {

                saturation = config.saturation;
            } else {

                final JsonObject saturationRun = runOnce(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE);
                saturation = saturationRun
                        .getAsJsonObject(MEASUREMENT_KEY)
                        .get(THROUGHPUT_RATE)
                        .getAsDouble();
            }
            rate = saturation * config.rateFraction;
        }
        final List<JsonObject> runs = new ArrayList<>();
        for (int i = 0; i < config.repetitions; i++) {
            runs.add(runOnce(rate, RunConfig.LoadModelMode.CONFIGURED));
        }
        return buildResult(runs, saturation, rate);
    }

    JsonObject executeStall() throws RunFailed, IOException, InterruptedException {
        try {
            prepareKeystore();
            return stallOnce();
        } finally {
            cleanupKeystore();
        }
    }

    private JsonObject stallOnce() throws RunFailed, IOException, InterruptedException {
        lastClosed = null;
        Process server = null;
        Process peer = null;
        try {
            final List<String> args = config.childArgs(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE, keystorePath);
            server = start(List.of(SERVER_ROLE), args);
            final StderrCapture serverErr = new StderrCapture(server.getErrorStream());
            final Lines serverLines = new Lines(server.getInputStream());
            final int port = awaitReady(server, serverLines, serverErr);

            final List<String> peerArgs = new ArrayList<>(args);
            peerArgs.addAll(List.of("--port", String.valueOf(port)));
            peer = start(List.of(LOADGEN_ROLE), peerArgs);
            final StderrCapture peerErr = new StderrCapture(peer.getErrorStream());
            final Lines peerLines = new Lines(peer.getInputStream());
            awaitLine(peerLines, "PEER_READY", peer, peerErr, Duration.ofSeconds(60), "상대");

            final long baseline =
                    sampleServer(server, serverLines, serverErr).get(RSS_BYTES).getAsLong();
            if (lastClosed != null) {
                throw new RunFailed("상대를 멈추기 전에 이미 연결이 끊겼다: " + lastClosed);
            }
            stopProcess(peer, "STOP");
            final long stoppedAt = System.nanoTime();
            final long deadline = stoppedAt + config.maxWaitNanos();
            String closedJson = null;
            long detectedAt = 0;
            long end = baseline;
            long peak = baseline;
            while (System.nanoTime() < deadline) {
                end = sampleServer(server, serverLines, serverErr)
                        .get(RSS_BYTES)
                        .getAsLong();
                peak = Math.max(peak, end);
                if (lastClosed != null) {
                    closedJson = lastClosed;
                    detectedAt = System.nanoTime();
                    final JsonObject notice = JsonParser.parseString(closedJson).getAsJsonObject();

                    if (!Objects.equals(notice.get("kind").getAsString(), "ERROR_CLOSE")
                            || notice.get("errorCode").getAsLong() != UNRESPONSIVE) {
                        stopProcess(peer, "CONT");
                        throw new RunFailed("연결이 예상한 확인 대기 초과(ERROR_CLOSE, 오류 코드 " + UNRESPONSIVE
                                + ")가 아닌 다른 원인으로 끊겼다: " + closedJson);
                    }
                    break;
                }
                Thread.sleep(Duration.ofMillis(250));
            }
            stopProcess(peer, "CONT");
            if (closedJson == null) {
                throw new RunFailed("쓰기가 막힌 연결이 " + config.maxWaitMillis()
                        + "ms 안에 감지되어 끊기지 않았다(유휴 PING 간격 " + config.idlePingMillis() + "ms, 확인 대기 "
                        + config.ackTimeoutMillis() + "ms). 서버 RSS 증가 "
                        + (peak - baseline) + "바이트");
            }

            final JsonObject stall = new JsonObject();
            stall.addProperty("detected", true);
            stall.addProperty("detectionMillis", Math.max(1, (detectedAt - stoppedAt) / 1_000_000));
            stall.add("close", JsonParser.parseString(closedJson).getAsJsonObject());
            final JsonObject memory = new JsonObject();
            memory.addProperty("baselineRssBytes", baseline);
            memory.addProperty("peakRssBytes", peak);
            memory.addProperty("peakGrowthBytes", peak - baseline);
            memory.addProperty("endRssBytes", end);
            stall.add("memory", memory);
            stall.addProperty("idlePingMillis", config.idlePingMillis());
            stall.addProperty("ackTimeoutMillis", config.ackTimeoutMillis());
            stall.addProperty("maxWaitMillis", config.maxWaitMillis());
            stall.addProperty("bodyBytes", config.bodyBytes);

            final JsonObject result = new JsonObject();
            result.addProperty("schemaVersion", 1);
            result.addProperty("kind", "write-stall");
            result.addProperty("status", "OK");
            result.add("metadata", stallMetadata());
            result.add("stall", stall);
            return result;
        } finally {
            try {
                if (peer != null) {
                    stopProcess(peer, "CONT");
                }
            } catch (RunFailed failure) {
                LOGGER.log(System.Logger.Level.WARNING, "stall 테스트 상대 프로세스 재개 실패", failure);
            } finally {
                try {
                    terminate(peer);
                } finally {
                    terminate(server);
                }
            }
        }
    }

    private JsonObject stallMetadata() {
        final JsonObject config = new JsonObject();
        config.addProperty("transport", this.config.transport);
        config.addProperty(TLS_KEY, this.config.tls);
        if (!this.config.tls) {
            config.addProperty("plaintextControl", true);
        }
        final JsonObject metadata = environmentMetadata();
        metadata.add("config", config);
        return metadata;
    }

    private static void stopProcess(final Process process, final String signal) throws RunFailed, InterruptedException {
        try {
            final Process kill = new ProcessBuilder("kill", "-" + signal, String.valueOf(process.pid()))
                    .redirectErrorStream(true)
                    .start();
            if (!kill.waitFor(Duration.ofSeconds(10)) || kill.exitValue() != 0) {
                throw new RunFailed("kill -" + signal + " 실패: 쓰기 정체 시나리오는 kill 명령이 있는 Linux가 필요하다");
            }
        } catch (IOException e) {
            throw new RunFailed("kill 명령을 실행할 수 없다: 쓰기 정체 시나리오는 kill 명령이 필요하다(" + e.getMessage() + ")", e);
        }
    }

    private static void awaitLine(
            final Lines lines,
            final String expected,
            final Process process,
            final StderrCapture err,
            final Duration limit,
            final String who)
            throws RunFailed, InterruptedException {
        final long end = System.nanoTime() + limit.toNanos();
        while (System.nanoTime() < end) {
            final String line = lines.poll(100);
            if (line == null) {
                continue;
            }
            if (line.equals(expected)) {
                return;
            }
            if (Objects.equals(line, Lines.EOF)) {
                break;
            }
        }
        throw new RunFailed(
                who + " 프로세스가 " + expected + "를 알리지 않았다(종료 코드 " + exitCode(process) + EXIT_DELIMITER + err.text());
    }

    private JsonObject runOnce(final double rate, final RunConfig.LoadModelMode loadModelMode)
            throws RunFailed, IOException, InterruptedException {
        serverSeries.clear();
        Process server = null;
        Process loadgen = null;
        try {
            final List<String> args = config.childArgs(rate, loadModelMode, keystorePath);
            server = start(List.of(SERVER_ROLE), args);
            final StderrCapture serverErr = new StderrCapture(server.getErrorStream());
            lastServerErr = serverErr;
            final Lines serverLines = new Lines(server.getInputStream());
            final int port = awaitReady(server, serverLines, serverErr);

            if (config.killServerAfter != null) {
                scheduleKill(server, config.killServerAfter);
            }

            final List<String> loadgenArgs = new ArrayList<>(args);
            loadgenArgs.addAll(List.of("--port", String.valueOf(port)));
            loadgen = start(List.of(LOADGEN_ROLE), loadgenArgs);
            final StderrCapture loadgenErr = new StderrCapture(loadgen.getErrorStream());
            final Lines loadgenLines = new Lines(loadgen.getInputStream());
            final LoadGenOutcome outcome =
                    awaitLoadGen(loadgen, loadgenLines, loadgenErr, server, serverLines, serverErr);
            lastRaw = JsonParser.parseString(outcome.resultLine).getAsJsonObject();
            return runJson(lastRaw, outcome.serverResources, server.pid(), loadgen.pid());
        } finally {
            terminate(loadgen);
            terminate(server);
        }
    }

    private static JsonObject runJson(
            final JsonObject raw, final JsonObject serverResources, final long serverPid, final long loadgenPid)
            throws RunFailed {
        final long measureNanos = raw.get("measureNanos").getAsLong();
        if (measureNanos <= 0) {
            throw new RunFailed("부하 생성기가 측정 구간이 시작되기 전에 도착률 일정을 지키지 못해 포기했다. 도착률을 낮추거나 코어를 나눠 다시 잰다");
        }
        final double seconds = measureNanos / 1e9;
        final long responses = raw.get("responses").getAsLong();
        final long windowResponses = raw.get("windowResponses").getAsLong();
        final JsonObject measurement = new JsonObject();
        measurement.addProperty("requests", raw.get("requests").getAsLong());
        measurement.addProperty("responses", responses);
        measurement.addProperty("errors", raw.get("errors").getAsLong());
        measurement.addProperty(UNKNOWN, raw.get(UNKNOWN).getAsLong());
        measurement.addProperty("measureSeconds", seconds);

        measurement.addProperty(THROUGHPUT_RATE, windowResponses / seconds);
        measurement.add(LATENCY_MICROS, raw.get(LATENCY_MICROS));
        measurement.add("latencyBasis", raw.get("latencyBasis"));
        measurement.add("sendLagP99Micros", raw.get("sendLagP99Micros"));
        measurement.add("loadgenBottleneck", raw.get("loadgenBottleneck"));
        if (raw.has(TLS_KEY)) {
            measurement.add("negotiatedTls", raw.get(TLS_KEY));
        }
        final JsonObject resources = new JsonObject();
        resources.add(SERVER_ROLE, serverResources);
        resources.add(LOADGEN_ROLE, raw.get("resources"));
        measurement.add("resources", resources);
        final JsonObject processes = new JsonObject();
        processes.addProperty(SERVER_ROLE, serverPid);
        processes.addProperty(LOADGEN_ROLE, loadgenPid);
        final JsonObject run = new JsonObject();
        run.add(MEASUREMENT_KEY, measurement);
        run.add("processes", processes);
        return run;
    }

    private Process start(final List<String> role, final List<String> args) throws IOException {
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

    private static int awaitReady(final Process server, final Lines serverLines, final StderrCapture serverErr)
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
        throw new RunFailed("서버 프로세스가 준비되지 않았다(종료 코드 " + exitCode(server) + EXIT_DELIMITER + serverErr.text());
    }

    private static final class LoadGenOutcome {
        final String resultLine;
        final JsonObject serverResources;

        LoadGenOutcome(final String resultLine, final JsonObject serverResources) {
            this.resultLine = resultLine;
            this.serverResources = serverResources;
        }
    }

    private LoadGenOutcome awaitLoadGen(
            final Process loadgen,
            final Lines loadgenLines,
            final StderrCapture loadgenErr,
            final Process server,
            final Lines serverLines,
            final StderrCapture serverErr)
            throws RunFailed, InterruptedException {
        final long limit = System.nanoTime() + config.loadgenLimitNanos();
        JsonObject serverStart = null;
        JsonObject serverEnd = null;
        String resultLine = null;
        long nextSoakSample = System.nanoTime();
        while (System.nanoTime() < limit) {
            final String line = loadgenLines.poll(50);
            if (!server.isAlive()) {
                throw new RunFailed("서버 프로세스가 비정상 종료했다(종료 코드 " + exitCode(server) + EXIT_DELIMITER + serverErr.text());
            }
            if (config.soak && serverStart != null && serverEnd == null && System.nanoTime() >= nextSoakSample) {
                serverSeries.add(sampleServer(server, serverLines, serverErr));
                nextSoakSample = System.nanoTime() + config.sampleIntervalNanos();
            }
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, Lines.EOF)) {
                loadgen.waitFor(Duration.ofSeconds(10));
                if (loadgen.isAlive() || loadgen.exitValue() != 0) {
                    throw new RunFailed(
                            "부하 생성기 프로세스가 비정상 종료했다(종료 코드 " + exitCode(loadgen) + EXIT_DELIMITER + loadgenErr.text());
                }
                if (resultLine == null || serverStart == null || serverEnd == null) {
                    throw new RunFailed("부하 생성기가 결과를 내지 않았다: " + loadgenErr.text());
                }
                return new LoadGenOutcome(resultLine, ResourceSampler.delta(serverStart, serverEnd));
            }
            if (Objects.equals(line, "PHASE MEASURE_START")) {
                serverStart = sampleServer(server, serverLines, serverErr);
                serverSeries.add(serverStart);
                nextSoakSample = System.nanoTime() + config.sampleIntervalNanos();
            } else if (Objects.equals(line, "PHASE MEASURE_END")) {
                serverEnd = sampleServer(server, serverLines, serverErr);
                serverSeries.add(serverEnd);
            } else if (line.startsWith("{")) {
                resultLine = line;
            }
        }
        throw new RunFailed("부하 생성기가 제한 시간 안에 끝나지 않았다");
    }

    @SuppressWarnings({"PMD.UnusedAssignment", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "PMD.UnusedAssignment",
            reason =
                    "The caller reads lastClosed after sampleServer returns; PMD does not track this cross-method field use.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Sampling requires writing the command to the child Process input stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject sampleServer(final Process server, final Lines serverLines, final StderrCapture serverErr)
            throws RunFailed, InterruptedException {
        try {
            server.getOutputStream().write("SAMPLE\n".getBytes(StandardCharsets.UTF_8));
            server.getOutputStream().flush();
        } catch (IOException e) {
            throw new RunFailed("서버 프로세스가 비정상 종료했다(종료 코드 " + exitCode(server) + EXIT_DELIMITER + serverErr.text(), e);
        }
        final long limit = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < limit) {
            final String line = serverLines.poll(100);
            if (line == null) {
                continue;
            }
            if (Objects.equals(line, Lines.EOF)) {
                break;
            }
            if (line.startsWith("CLOSED ")) {
                lastClosed = line.substring("CLOSED ".length());
            }
            if (line.startsWith("SAMPLE ")) {
                return JsonParser.parseString(line.substring("SAMPLE ".length()))
                        .getAsJsonObject();
            }
        }
        throw new RunFailed("서버 프로세스가 자원 표본에 답하지 않았다(종료 코드 " + exitCode(server) + EXIT_DELIMITER + serverErr.text());
    }

    private static final class Lines {
        static final String EOF = "\u0000EOF";
        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        Lines(final InputStream stream) {
            final Thread thread = new Thread(() -> {
                try (BufferedReader reader =
                        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                        queue.add(line);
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

    private JsonObject buildResult(final List<JsonObject> runs, final @Nullable Double saturation, final double rate) {
        final JsonObject config = new JsonObject();

        config.addProperty("transport", this.config.transport);
        config.addProperty("loadgenTransport", this.config.loadgenTransport);
        config.addProperty("binding", this.config.binding);
        if (Objects.equals(this.config.transport, "netty")) {
            config.addProperty("nettyEventLoops", ServerRole.NETTY_EVENT_LOOPS);
        }
        config.addProperty(TLS_KEY, this.config.tls);
        if (this.config.tls) {
            final JsonObject policy = new JsonObject();
            policy.addProperty("protocol", LoadTls.PROTOCOL);
            policy.addProperty("cipherSuite", LoadTls.CIPHER_SUITE);
            policy.addProperty("provider", "JDK default");
            config.add("tlsPolicy", policy);
        } else {

            config.addProperty("plaintextControl", true);
        }
        config.addProperty("connections", this.config.connections);
        config.addProperty("bodyBytes", this.config.bodyBytes);
        config.addProperty("inflight", this.config.effectiveInflight());
        config.addProperty("loadModel", this.config.openLoop ? "open-loop" : "closed-loop");
        if (this.config.openLoop) {
            config.addProperty("rateTargetPerSecond", rate);
            if (saturation != null) {
                config.addProperty("saturationThroughputPerSecond", saturation);
                config.addProperty("rateFractionOfSaturation", this.config.rateFraction);
            }
        }
        config.addProperty("warmupMillis", this.config.warmupMillis());
        config.addProperty("measureMillis", this.config.measureMillis());
        config.addProperty("repetitions", this.config.repetitions);
        if (this.config.serverDelayNanos() != 0) {
            config.addProperty("serverDelayMillis", this.config.serverDelayMillis());
        }

        final JsonObject metadata = environmentMetadata();
        metadata.add("config", config);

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

    private static JsonObject summary(final List<JsonObject> runs) {
        final JsonObject summary = new JsonObject();
        summary.add(THROUGHPUT_RATE, stats(runs, m -> m.get(THROUGHPUT_RATE).getAsDouble()));
        final JsonObject latency = new JsonObject();
        for (final String percentile : new String[] {"p50", "p99", "p999", "max"}) {
            latency.add(
                    percentile,
                    stats(
                            runs,
                            m -> m.getAsJsonObject(LATENCY_MICROS)
                                    .get(percentile)
                                    .getAsDouble()));
        }
        summary.add(LATENCY_MICROS, latency);
        return summary;
    }

    private static JsonObject stats(final List<JsonObject> runs, final ToDoubleFunction<JsonObject> value) {
        final double[] values = runs.stream()
                .mapToDouble(run -> value.applyAsDouble(run.getAsJsonObject(MEASUREMENT_KEY)))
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

    static JsonObject environmentMetadata() {
        final JsonObject metadata = new JsonObject();
        metadata.addProperty("jdk", System.getProperty("java.vm.name") + " " + System.getProperty("java.version"));
        metadata.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        metadata.addProperty("cores", Runtime.getRuntime().availableProcessors());
        metadata.addProperty("gitSha", gitSha());
        return metadata;
    }

    private static final class GitSha {
        private static final String VALUE = readGitSha();
    }

    static String gitSha() {
        return GitSha.VALUE;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Reading Git output requires consuming the child Process input stream.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String readGitSha() {
        String sha = UNKNOWN;
        try {
            final Process process = new ProcessBuilder("git", "rev-parse", "HEAD")
                    .redirectErrorStream(true)
                    .start();
            if (process.waitFor(Duration.ofSeconds(5))) {
                final String output =
                        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                if (process.exitValue() == 0 && !output.isEmpty()) {
                    sha = output;
                }
            } else {
                process.destroyForcibly();
            }
        } catch (IOException | InterruptedException e) {
            sha = UNKNOWN;
        }
        return sha;
    }

    private static void scheduleKill(final Process server, final Duration after) {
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
            reason = "Terminating a child Process requires closing its input stream before waiting or destroying it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void terminate(final @Nullable Process process) throws InterruptedException {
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

    private static String exitCode(final Process process) {
        return process.isAlive() ? "실행 중" : String.valueOf(process.exitValue());
    }

    static final class StderrCapture {
        private static final int MAX_LOG_LINES = 20;
        private static final int MAX_LINE_CHARS = 2_048;
        private static final int MAX_LOG_CHARS = 16_384;
        private final ArrayDeque<String> lines = new ArrayDeque<>();
        private final ArrayDeque<String> leakLines = new ArrayDeque<>();
        private long totalLeakCount;

        private final Thread reader;

        StderrCapture(final InputStream stream) {
            final Thread thread = new Thread(() -> {
                final StringBuilder line = new StringBuilder(MAX_LINE_CHARS + 1);
                final StringBuilder marker = new StringBuilder();
                boolean leak = false;
                try {
                    final Reader input = new InputStreamReader(stream, StandardCharsets.UTF_8);
                    for (int ch = input.read(); ch >= 0; ch = input.read()) {
                        if (ch == LINE_FEED) {
                            record(line, leak);
                            line.setLength(0);
                            marker.setLength(0);
                            leak = false;
                            continue;
                        }
                        if (line.length() < MAX_LINE_CHARS) {
                            line.append((char) ch);
                        }
                        if (marker.length() == MAX_MARKER_SIZE) {
                            marker.deleteCharAt(0);
                        }
                        marker.append((char) ch);
                        final boolean wasLeak = leak;
                        leak |= marker.indexOf("LEAK:") >= 0;
                        if (!wasLeak && leak && line.length() == MAX_LINE_CHARS) {
                            line.setLength(MAX_LINE_CHARS - 5);
                            line.append("LEAK:");
                        }
                    }
                    if (!line.isEmpty() || leak) {
                        record(line, leak);
                    }
                } catch (IOException failure) {
                    LOGGER.log(System.Logger.Level.DEBUG, "부하 자식 프로세스 표준 오류 읽기 실패", failure);
                }
            });
            thread.setDaemon(true);
            thread.start();
            this.reader = thread;
        }

        void drain() throws InterruptedException {
            reader.join(2_000);
        }

        private synchronized void record(final StringBuilder line, final boolean leak) {
            final String text = line.toString();
            if (lines.size() == MAX_LOG_LINES) {
                lines.removeFirst();
            }
            lines.addLast(text);
            if (leak) {
                totalLeakCount++;
                if (leakLines.size() == MAX_LOG_LINES) {
                    leakLines.removeFirst();
                }
                leakLines.addLast(text);
            }
        }

        synchronized long leakCount() {
            return totalLeakCount;
        }

        synchronized List<String> leakLines() {
            return List.copyOf(leakLines);
        }

        synchronized String text() {
            String text = String.join("\n", lines);
            if (text.length() > MAX_LOG_CHARS) {
                text = text.substring(text.length() - MAX_LOG_CHARS);
            }
            return text.isEmpty() ? "(표준 오류 없음)" : text;
        }
    }
}
