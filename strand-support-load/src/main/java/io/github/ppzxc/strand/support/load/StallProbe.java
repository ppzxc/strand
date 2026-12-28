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

final class StallProbe {
    private static final System.Logger LOGGER = System.getLogger(StallProbe.class.getName());
    private static final long UNRESPONSIVE = 6;

    private final RunConfig config;
    private final @Nullable LoadKeys keys;

    StallProbe(final RunConfig config, final @Nullable LoadKeys keys) {
        this.config = config;
        this.keys = keys;
    }

    JsonObject run() throws RunFailed, IOException, InterruptedException {
        final List<Child> children = new ArrayList<>();
        try {
            final List<String> args = config.childArgs(0, RunConfig.LoadModelMode.CLOSED_OVERRIDE);
            final Child server = Child.start(config, ChildProcess.SERVER_ROLE, 0, args);
            children.add(server);
            final int port =
                    server.awaitReady(keys == null ? null : keys.keyStore).port();

            final List<String> peerArgs = new ArrayList<>(args);
            peerArgs.addAll(List.of("--port", String.valueOf(port)));
            final Child peer = Child.start(config, ChildProcess.LOADGEN_ROLE, 0, peerArgs);
            children.add(peer);
            peer.awaitReady(keys == null ? null : keys.certificate);
            final ChildProcess.ServerSample baselineSample = server.sample();
            if (!baselineSample.closedJson().isEmpty()) {
                throw new RunFailed("상대를 멈추기 전에 이미 연결이 끊겼다: " + baselineSample.closedJson());
            }
            final long baseline =
                    baselineSample.resources().get(ResourceSampler.RSS_BYTES).getAsLong();
            return stallJson(detectAndResume(server, peer, baseline));
        } finally {
            Child.stopAll(children);
        }
    }

    private StallMeasurement detectAndResume(final Child server, final Child peer, final long baseline)
            throws RunFailed, InterruptedException {
        try {
            return detectStall(server, peer, baseline);
        } finally {
            resume(peer);
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
    private StallMeasurement detectStall(final Child server, final Child peer, final long baseline)
            throws RunFailed, InterruptedException {
        long peak = baseline;
        long end = baseline;
        long detectedAt = 0;
        String closedJson = "";
        stopProcess(peer.process, "STOP");
        final long stoppedAt = System.nanoTime();
        final long deadline = stoppedAt + config.maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            final ChildProcess.ServerSample sample = server.sample();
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
        stopProcess(peer.process, "CONT");
        if (closedJson.isEmpty()) {
            throw new RunFailed("쓰기가 막힌 연결이 " + config.maxWait.toMillis()
                    + "ms 안에 감지되어 끊기지 않았다(유휴 PING 간격 " + config.idlePing.toMillis() + "ms, 확인 대기 "
                    + config.ackTimeout.toMillis() + "ms). 서버 RSS 증가 " + (peak - baseline) + "바이트");
        }
        return new StallMeasurement(baseline, peak, end, stoppedAt, detectedAt, closedJson);
    }

    private static void requireExpectedStallClose(final Child peer, final String closedJson)
            throws RunFailed, InterruptedException {
        final JsonObject notice = JsonParser.parseString(closedJson).getAsJsonObject();
        if (!Objects.equals(notice.get("kind").getAsString(), "ERROR_CLOSE")
                || notice.get("errorCode").getAsLong() != UNRESPONSIVE) {
            stopProcess(peer.process, "CONT");
            throw new RunFailed(
                    "연결이 예상한 확인 대기 초과(ERROR_CLOSE, 오류 코드 " + UNRESPONSIVE + ")가 아닌 다른 원인으로 끊겼다: " + closedJson);
        }
    }

    @SuppressWarnings({"PMD.LawOfDemeter"})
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
        stall.addProperty("bodyBytes", config.requestBytes);

        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "write-stall");
        result.addProperty("status", "OK");
        result.add("metadata", LoadRunReport.stallMetadata(config));
        result.add("stall", stall);
        return result;
    }

    private static void resume(final Child peer) throws InterruptedException {
        try {
            stopProcess(peer.process, "CONT");
        } catch (RunFailed failure) {
            LOGGER.log(System.Logger.Level.WARNING, "stall 테스트 상대 프로세스 재개 실패", failure);
        }
    }

    private record StallMeasurement(
            long baseline, long peak, long end, long stoppedAt, long detectedAt, String closedJson) {}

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
}
