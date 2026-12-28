package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

final class OverloadReport {
    private static final int HEALTHY_SECONDS = 5;
    private static final int BASELINE = 0;
    private static final int RECOVERY = 2;

    private final LoadPhase[] schedule;
    private final LoadWindow[] phases;
    private final LoadWindow[] windows;
    private final JsonObject server;
    private final double limit;

    OverloadReport(final List<LoadPhase> schedule, final LoadProcessRunner.Result completed, final double limit) {
        this.schedule = schedule.toArray(LoadPhase[]::new);
        this.phases = LoadWindow.decode(completed.raw().getAsJsonArray(LoadTimeline.PHASES));
        this.windows = LoadWindow.decode(completed.raw().getAsJsonArray(LoadTimeline.WINDOWS));
        this.server = ResourceSampler.byPhase(completed.serverSeries());
        this.limit = limit;
    }

    void addTo(final JsonObject result, final Judgement judgement) {
        final JsonArray phaseArray = new JsonArray();
        IntStream.range(0, phases.length).mapToObj(this::phaseJson).forEach(phaseArray::add);
        result.add("phases", phaseArray);
        final JsonArray windowArray = new JsonArray();
        IntStream.range(0, windows.length).mapToObj(this::windowJson).forEach(windowArray::add);
        result.add("windows", windowArray);
        judgement.requireZero(phases[BASELINE].failures(), "baselineWithoutFailure", "기준 구간의 실패");
        result.add("recovery", recoveryJson(judgement));
    }

    private JsonObject phaseJson(final int index) {
        final LoadPhase phase = schedule[index];
        final LoadWindow window = phases[index];
        final double throughput = window.responses() / (double) phase.seconds();
        final JsonObject json = window.summary();
        json.addProperty("name", phase.name());
        json.addProperty("rateTargetPerSecond", phase.ratePerSecond());
        json.addProperty("seconds", phase.seconds());
        json.addProperty("throughputPerSecond", throughput);
        json.addProperty("throughputRatioToLimit", throughput / limit);
        json.add("server", server.get(phase.name()));
        return json;
    }

    private JsonObject windowJson(final int second) {
        final LoadWindow window = windows[second];
        final JsonObject json = window.counts();
        json.addProperty("second", second);
        json.addProperty("phase", schedule[(int) (second / schedule[BASELINE].seconds())].name());
        json.addProperty("p99Micros", window.p99Micros());
        return json;
    }

    private JsonObject recoveryJson(final Judgement judgement) {
        final int length = (int) schedule[RECOVERY].seconds();
        final long baselineP99 = phases[BASELINE].p99Micros();
        final int drop = windows.length - length;
        final int recoveredAt = IntStream.rangeClosed(0, length - HEALTHY_SECONDS)
                .filter(start -> Arrays.stream(windows, drop + start, drop + start + HEALTHY_SECONDS)
                        .allMatch(second -> second.everyRequestSucceededWithin(2 * baselineP99)))
                .findFirst()
                .orElse(-1);
        final JsonObject json = new JsonObject();
        json.addProperty("recovered", recoveredAt >= 0);
        json.addProperty("baselineP99Micros", baselineP99);
        json.addProperty("p99LimitMicros", 2 * baselineP99);
        if (recoveredAt >= 0) {
            json.addProperty("seconds", recoveredAt);
        } else if (Arrays.stream(windows, drop, windows.length).anyMatch(window -> window.requests() == 0)) {
            judgement.inconclusive("회복 구간에 요청이 하나도 없는 1초 창이 있어 회복을 판정할 수 없다. 도착률이 너무 낮거나 부하 생성기가 멈췄다");
        } else {
            judgement.violated("recovery", "부하를 내린 뒤 " + length + "초 안에 회복하지 못했다");
        }
        return json;
    }
}
