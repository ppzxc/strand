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

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason = "The stall probe sleeps between process samples to measure delayed connection closure.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class StallProbe {
    private static final System.Logger LOGGER = System.getLogger(StallProbe.class.getName());
    private static final String SERVER_ROLE = "server";
    private static final String LOADGEN_ROLE = "loadgen";
    private static final String ERROR_DETAILS = "): ";
    private static final long UNRESPONSIVE = 6;

    private final RunConfig config;
    private final String keystorePath;

    StallProbe(final RunConfig config, final String keystorePath) {
        this.config = config;
        this.keystorePath = keystorePath;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The method starts child processes before reading their streams and readiness state; hoisting these initializers changes process and timing order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    JsonObject run() throws RunFailed, IOException, InterruptedException {
        Process server = null;
        Process peer = null;
        try {
            final List<String> args = config.childArgs(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE, keystorePath);
            server = ChildProcess.start(config, List.of(SERVER_ROLE), args);
            final StderrCapture serverErr = new StderrCapture(server.getErrorStream());
            final ChildProcess.Lines serverLines = new ChildProcess.Lines(server.getInputStream());
            final int port = ChildProcess.awaitReady(server, serverLines, serverErr);

            final List<String> peerArgs = new ArrayList<>(args);
            peerArgs.addAll(List.of("--port", String.valueOf(port)));
            peer = ChildProcess.start(config, List.of(LOADGEN_ROLE), peerArgs);
            final StderrCapture peerErr = new StderrCapture(peer.getErrorStream());
            final ChildProcess.Lines peerLines = new ChildProcess.Lines(peer.getInputStream());
            awaitLine(peerLines, "PEER_READY", peer, peerErr, Duration.ofSeconds(60), "상대");
            final ChildProcess.ServerSample baselineSample = ChildProcess.sampleServer(server, serverLines, serverErr);
            if (!baselineSample.closedJson().isEmpty()) {
                throw new RunFailed("상대를 멈추기 전에 이미 연결이 끊겼다: " + baselineSample.closedJson());
            }
            final long baseline =
                    baselineSample.resources().get(ResourceSampler.RSS_BYTES).getAsLong();
            final StallMeasurement measurement = detectStall(server, peer, serverLines, serverErr, baseline);
            return stallJson(measurement);
        } finally {
            cleanupStall(peer, server);
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "RunConfig is an immutable value carrier; stall detection reads its time limits and expected close details.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; stall timing and samples stay initialized beside their source operations.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private StallMeasurement detectStall(
            final Process server,
            final Process peer,
            final ChildProcess.Lines serverLines,
            final StderrCapture serverErr,
            final long baseline)
            throws RunFailed, InterruptedException {
        long peak = baseline;
        long end = baseline;
        long detectedAt = 0;
        String closedJson = "";
        stopProcess(peer, "STOP");
        final long stoppedAt = System.nanoTime();
        final long deadline = stoppedAt + config.maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            final ChildProcess.ServerSample sample = ChildProcess.sampleServer(server, serverLines, serverErr);
            end = sample.resources().get(ResourceSampler.RSS_BYTES).getAsLong();
            peak = Math.max(peak, end);
            if (!sample.closedJson().isEmpty()) {
                closedJson = sample.closedJson();
                detectedAt = System.nanoTime();
                requireExpectedStallClose(peer, closedJson);
                break;
            }
            Thread.sleep(Duration.ofMillis(250));
        }
        stopProcess(peer, "CONT");
        if (closedJson.isEmpty()) {
            throw new RunFailed("쓰기가 막힌 연결이 " + config.maxWait.toMillis()
                    + "ms 안에 감지되어 끊기지 않았다(유휴 PING 간격 " + config.idlePing.toMillis() + "ms, 확인 대기 "
                    + config.ackTimeout.toMillis() + "ms). 서버 RSS 증가 " + (peak - baseline) + "바이트");
        }
        return new StallMeasurement(baseline, peak, end, stoppedAt, detectedAt, closedJson);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; the parsed close notice stays beside its source string.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void requireExpectedStallClose(final Process peer, final String closedJson)
            throws RunFailed, InterruptedException {
        final JsonObject notice = JsonParser.parseString(closedJson).getAsJsonObject();
        if (!Objects.equals(notice.get("kind").getAsString(), "ERROR_CLOSE")
                || notice.get("errorCode").getAsLong() != UNRESPONSIVE) {
            stopProcess(peer, "CONT");
            throw new RunFailed(
                    "연결이 예상한 확인 대기 초과(ERROR_CLOSE, 오류 코드 " + UNRESPONSIVE + ")가 아닌 다른 원인으로 끊겼다: " + closedJson);
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "RunConfig is an immutable value carrier; this method serializes one stall measurement.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The stall JSON is initialized after detection and emitted as one result.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject stallJson(final StallMeasurement measurement) {
        final JsonObject stall = new JsonObject();
        stall.addProperty("detected", true);
        stall.addProperty(
                "detectionMillis", Math.max(1, (measurement.detectedAt() - measurement.stoppedAt()) / 1_000_000));
        stall.add("close", JsonParser.parseString(measurement.closedJson()).getAsJsonObject());
        final JsonObject memory = new JsonObject();
        memory.addProperty("baselineRssBytes", measurement.baseline());
        memory.addProperty("peakRssBytes", measurement.peak());
        memory.addProperty("peakGrowthBytes", measurement.peak() - measurement.baseline());
        memory.addProperty("endRssBytes", measurement.end());
        stall.add("memory", memory);
        stall.addProperty("idlePingMillis", config.idlePing.toMillis());
        stall.addProperty("ackTimeoutMillis", config.ackTimeout.toMillis());
        stall.addProperty("maxWaitMillis", config.maxWait.toMillis());
        stall.addProperty("bodyBytes", config.bodyBytes);

        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "write-stall");
        result.addProperty("status", "OK");
        result.add("metadata", LoadRunReport.stallMetadata(config));
        result.add("stall", stall);
        return result;
    }

    private static void cleanupStall(final @Nullable Process peer, final @Nullable Process server)
            throws InterruptedException {
        try {
            if (peer != null) {
                stopProcess(peer, "CONT");
            }
        } catch (RunFailed failure) {
            LOGGER.log(System.Logger.Level.WARNING, "stall 테스트 상대 프로세스 재개 실패", failure);
        } finally {
            try {
                ChildProcess.terminate(peer);
            } finally {
                ChildProcess.terminate(server);
            }
        }
    }

    private record StallMeasurement(
            long baseline, long peak, long end, long stoppedAt, long detectedAt, String closedJson) {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void awaitLine(
            final ChildProcess.Lines lines,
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
            if (Objects.equals(line, ChildProcess.Lines.EOF)) {
                break;
            }
        }
        throw new RunFailed(who + " 프로세스가 " + expected + "를 알리지 않았다(종료 코드 " + ChildProcess.exitCode(process)
                + ERROR_DETAILS + err.text());
    }
}
